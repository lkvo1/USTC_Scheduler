"""Publish APKs submitted by the authorized GitHub release operator."""

import argparse
import hashlib
import json
import logging
import os
from pathlib import Path
import re
import shutil
import subprocess
from zipfile import BadZipFile, ZIP_STORED, ZipFile


COMMIT = re.compile(r"[0-9a-f]{40}")
VERSION = re.compile(r"[0-9]+\.[0-9]+\.[0-9]+")
PACKAGE = "cn.edu.ustc.scheduler"
MAX_APK = 24 * 1024 * 1024
ASSET = "release-request.zip"
STATUS = "ota-release"
SITE = "ustc-scheduler-update/site"
STAGING = "ustc-scheduler-update/release-staging"


class Rejected(Exception):
    pass


def require(condition, explanation):
    if not condition:
        raise Rejected(explanation)


def run(operation, *command, env=None, timeout=90):
    try:
        reply = subprocess.run(command, env=env, capture_output=True, timeout=timeout)
    except (OSError, subprocess.TimeoutExpired) as error:
        raise RuntimeError(f"{operation}: {type(error).__name__}") from error
    if reply.returncode:
        # Commands that handle signing credentials also use this helper.
        raise RuntimeError(f"{operation}: exit {reply.returncode}")
    return reply.stdout


def properties(path):
    return dict(line.split("=", 1) for line in path.read_text(encoding="utf-8-sig").splitlines()
                if line and not line.startswith(("#", "!")) and "=" in line)


def unpack(payload, destination):
    try:
        with ZipFile(payload) as archive:
            require(sorted(archive.namelist()) == ["app.apk", "request.json"], "发版包只能包含 APK 和请求信息")
            apk = archive.getinfo("app.apk")
            meta = archive.getinfo("request.json")
            require(0 < apk.file_size <= MAX_APK and 0 < meta.file_size <= 1024, "发版包大小无效")
            require(all(not item.flag_bits & 1 and item.compress_type == ZIP_STORED for item in (apk, meta)),
                    "请用项目脚本提交发版包")
            request = json.loads(archive.read(meta))
            require(isinstance(request, dict) and isinstance(request.get("commit"), str), "缺少源码提交 SHA")
            with archive.open(apk) as source, destination.open("wb") as target:
                shutil.copyfileobj(source, target)
            return request["commit"]
    except (BadZipFile, ValueError, RuntimeError) as error:
        raise Rejected("无法读取发版包，请重新提交") from error


def save_result(path, result):
    draft = path.with_suffix(".tmp")
    draft.write_text(json.dumps(result), encoding="utf-8")
    draft.replace(path)


class Publisher:
    def __init__(self, folder):
        self.folder = folder
        self.config = json.loads((folder / "config.json").read_text(encoding="utf-8-sig"))
        self.work = folder / "requests"
        self.work.mkdir(exist_ok=True)
        self.repo = "repos/" + self.config["repository"]

    def github(self, endpoint, *args):
        return run("GitHub API", self.config["gh"], "api", endpoint, *args)

    def github_json(self, endpoint, *args):
        return json.loads(self.github(endpoint, *args))

    def status(self, commit, state, description):
        self.github(f"{self.repo}/statuses/{commit}", "--method", "POST",
                    "-f", f"state={state}", "-f", f"context={STATUS}", "-f", f"description={description}")

    def requests(self):
        allowed = self.config["operator_id"]
        pages = self.github_json(f"{self.repo}/releases?per_page=100", "--paginate", "--slurp")
        for page in reversed(pages):
            for release in reversed(page):
                tag = release["tag_name"]
                commit = tag.removeprefix("release-request-")
                if (not release["draft"] or release["author"]["id"] != allowed
                        or not tag.startswith("release-request-") or not COMMIT.fullmatch(commit)):
                    continue
                for asset in release["assets"]:
                    if (asset["name"] == ASSET and asset["state"] == "uploaded"
                            and asset["uploader"]["id"] == allowed):
                        yield commit, asset

    def ssh(self, operation, command):
        return run(operation, self.config["ssh"], *self.ssh_options(), "-p", "12121",
                   self.config["host"], command)

    def ssh_options(self):
        return ["-o", "BatchMode=yes", "-o", "StrictHostKeyChecking=yes",
                "-o", "HostKeyAlias=[frp-end.com]:12121", "-o", "ConnectTimeout=10"]

    def upload(self, source, destination):
        run("上传发布文件", self.config["scp"], *self.ssh_options(), "-P", "12121",
            str(source), f'{self.config["host"]}:{destination}', timeout=180)

    def publisher(self, operation, *args):
        java = [self.config["java"], "-Dfile.encoding=UTF-8"]
        hosts_file = self.folder / "hosts"
        if hosts_file.exists():
            java += [f"-Djdk.net.hosts.file={hosts_file}"]
        return run(operation, *java, "-cp", str(self.folder / "lib" / "*"),
                   "cn.edu.ustc.scheduler.update.publisher.PublisherKt", *args,
                   "--package", PACKAGE, "--public-key", self.config["public_key"], timeout=180)

    def check_online(self, code=None, download=True):
        trust = ",".join(map(str, sorted(self.folder.glob("update_cert_*.pem"))))
        output = self.publisher(
            "公网校验", "check", "--base-url", self.config["base_url"],
            "--trust", trust, "--download", "true" if download else "false",
        ).decode("utf-8").strip()
        if code is not None and f"versionCode {code}）" not in output:
            raise RuntimeError("公网返回了另一个版本")
        return output

    def source(self, commit):
        main = self.github_json(f"{self.repo}/branches/main")["commit"]["sha"]
        if commit != main:
            ancestry = self.github_json(f"{self.repo}/compare/{commit}...{main}", "--jq", "{status}")
            require(ancestry["status"] == "ahead", "提交必须已合入 main")
        build = self.github(f"{self.repo}/contents/app/build.gradle.kts?ref={commit}",
                            "-H", "Accept: application/vnd.github.raw+json").decode("utf-8")
        version = re.search(r'^\s*versionName\s*=\s*"([^"]+)"', build, re.MULTILINE)
        code = re.search(r"^\s*versionCode\s*=\s*([0-9]+)", build, re.MULTILINE)
        require(version and code and VERSION.fullmatch(version[1]) and 0 < int(code[1]) < 2**31,
                "提交中的版本号无效")
        notes = self.github(f"{self.repo}/contents/release/releases.json?ref={commit}",
                            "-H", "Accept: application/vnd.github.raw+json")
        return version[1], int(code[1]), notes

    def badging(self, apk, version, code):
        text = run("检查 APK 元数据", self.config["aapt"], "dump", "badging", str(apk)).decode("utf-8", "replace")
        expected = f"package: name='{PACKAGE}' versionCode='{code}' versionName='{version}'"
        require(text.startswith(expected + " ") and not re.search(r"(?m)^application-debuggable\b", text),
                "APK 包名、版本或构建类型与源码不符")

    def sign(self, apk, signed, version, code):
        tools = Path(self.config["aapt"]).parent
        aligned = signed.with_name("aligned.apk")
        run("对齐 APK", str(tools / "zipalign.exe"), "-f", "-P", "16", "4", str(apk), str(aligned))
        signing = properties(Path(self.config["signing_properties"]))
        env = os.environ.copy()
        env["USTC_APK_STORE_PASS"] = signing["storePassword"]
        env["USTC_APK_KEY_PASS"] = signing["keyPassword"]
        apksigner = [self.config["java"], "-jar", str(tools / "lib" / "apksigner.jar")]
        run("正式签名", *apksigner, "sign", "--ks", signing["storeFile"], "--ks-key-alias", signing["keyAlias"],
            "--ks-pass", "env:USTC_APK_STORE_PASS", "--key-pass", "env:USTC_APK_KEY_PASS",
            "--out", str(signed), str(aligned), env=env)
        verified = run("验证正式签名", *apksigner, "verify", "--print-certs", str(signed)).decode("utf-8", "replace")
        require(f'certificate SHA-256 digest: {self.config["signer_digest"]}' in verified,
                "APK 正式签名与已发布证书不一致")
        self.badging(signed, version, code)
        return signing["manifestKey"]

    def publish(self, commit, asset, folder):
        version, code, notes = self.source(commit)
        asset_id = int(asset["id"])
        site = folder / "site"
        manifest = site / "update.json"
        old = self.ssh("读取发布清单", f"cat {SITE}/update.json")
        current = json.loads(json.loads(old)["manifest"])["versionCode"]
        if manifest.exists() and old == manifest.read_bytes():
            self.check_online(code)
            return version
        require(current < code, "versionCode 必须高于线上版本")
        self.check_online(current, download=False)
        apk_name = f"ustc-scheduler-{version}-{code}.apk"
        if not manifest.exists():
            require(0 < asset["size"] <= MAX_APK + 4096, "请求附件大小无效")
            data = self.github(f"{self.repo}/releases/assets/{asset_id}", "-H", "Accept: application/octet-stream")
            require(len(data) == asset["size"] and asset.get("digest") == "sha256:" + hashlib.sha256(data).hexdigest(),
                    "请求附件摘要不一致，请重新上传")
            archive = folder / ASSET
            archive.write_bytes(data)
            apk = folder / "app.apk"
            require(unpack(archive, apk) == commit, "附件中的提交与草稿请求名不符")
            self.badging(apk, version, code)
            signed = folder / "signed.apk"
            key = self.sign(apk, signed, version, code)
            release_notes = folder / "releases.json"
            release_notes.write_bytes(notes)
            self.publisher("签名更新清单", "package", "--apk", str(signed), "--version-name", version,
                           "--version-code", str(code), "--releases", str(release_notes),
                           "--key", key, "--out", str(site))
        remote = f"{STAGING}/{asset_id}"
        self.ssh("准备文件暂存", f"mkdir -p {remote}")
        self.upload(site / "apk" / apk_name, f"{remote}/{apk_name}")
        self.upload(manifest, f"{remote}/update.json")
        previous_digest = hashlib.sha256(old).hexdigest()
        apk_digest = hashlib.sha256((site / "apk" / apk_name).read_bytes()).hexdigest()
        self.ssh("切换线上版本", f"flock {STAGING}/publish.lock sh -c '"
                 f' test "$(sha256sum {SITE}/update.json | cut -c 1-64)" = {previous_digest} &&'
                 f' test "$(sha256sum {remote}/{apk_name} | cut -c 1-64)" = {apk_digest} &&'
                 f' (test ! -e {SITE}/apk/{apk_name} || '
                 f'test "$(sha256sum {SITE}/apk/{apk_name} | cut -c 1-64)" = {apk_digest}) &&'
                 f" mv {remote}/{apk_name} {SITE}/apk/{apk_name} &&"
                 f" mv {remote}/update.json {SITE}/update.json'")
        self.check_online(code)
        return version

    def report(self, commit, receipt, result):
        try:
            self.status(commit, result["state"], result["description"])
        except RuntimeError as error:
            logging.warning("%s 状态提交将重试 %s", commit[:12], error)
            return
        result["reported"] = True
        save_result(receipt, result)

    def poll(self):
        for commit, asset in self.requests():
            folder = self.work / str(int(asset["id"]))
            folder.mkdir(exist_ok=True)
            receipt = folder / "result.json"
            if receipt.exists():
                result = json.loads(receipt.read_text(encoding="utf-8"))
                if not result.get("reported"):
                    self.report(commit, receipt, result)
                continue
            try:
                version = self.publish(commit, asset, folder)
                state, description = "success", f"{version} 已通过应用内更新发布"
            except Rejected as error:
                state, description = "failure", str(error)
            except RuntimeError as error:
                logging.warning("%s 将重试 %s", commit[:12], error)
                continue
            result = {"state": state, "description": description}
            save_result(receipt, result)
            self.report(commit, receipt, result)
            logging.info("%s %s %s", commit[:12], state, description)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true", help="只读检查 GitHub 请求、SSH 和公网下载")
    args = parser.parse_args()
    folder = Path(__file__).resolve().parent
    logging.basicConfig(filename=folder / "worker.log", encoding="utf-8",
                        level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    publisher = Publisher(folder)
    try:
        if args.check:
            print(f"GitHub requests: {len(list(publisher.requests()))}")
            publisher.ssh("检查 SSH 发布通道", f"test -w {SITE} && command -v flock")
            print(publisher.check_online())
        else:
            publisher.poll()
    except (OSError, RuntimeError, ValueError) as error:
        logging.error("发布任务未完成 %s", error)
        raise SystemExit(1) from error


if __name__ == "__main__":
    main()
