"""Submit an unsigned APK and its source revision for delegated release."""

import argparse
import json
from pathlib import Path
import subprocess
import tempfile
from zipfile import ZIP_STORED, ZipFile


REPO = "lkvo1/USTC_Scheduler"
ROOT = Path(__file__).resolve().parents[1]


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT, text=True).strip()


def main():
    parser = argparse.ArgumentParser(description="提交 APK 给蜗壳日程发布机签名")
    parser.add_argument("apk", type=Path, help="从 main 构建的未签名 release APK")
    args = parser.parse_args()
    if not args.apk.is_file() or not 0 < args.apk.stat().st_size <= 24 * 1024 * 1024:
        parser.error("需要一个不超过 24 MiB 的未签名 APK")
    if git("status", "--porcelain", "--untracked-files=no"):
        parser.error("请先提交代码、版本号和发布说明")
    commit = git("rev-parse", "HEAD")
    tag = f"release-request-{commit}"
    with tempfile.TemporaryDirectory() as temp:
        artifact = Path(temp, "release-request.zip")
        with ZipFile(artifact, "w", compression=ZIP_STORED) as archive:
            archive.writestr("request.json", json.dumps({"commit": commit}))
            archive.write(args.apk, "app.apk")
        # Look for a draft for the same revision so a rejected asset can be replaced.
        drafts = json.loads(subprocess.check_output(
            ["gh", "api", "--paginate", "--slurp", f"repos/{REPO}/releases?per_page=100"],
            encoding="utf-8",
        ))
        exists = any(draft["draft"] and draft["tag_name"] == tag for page in drafts for draft in page)
        if exists:
            subprocess.run(["gh", "release", "upload", tag, str(artifact), "--clobber", "-R", REPO], check=True)
        else:
            subprocess.run(["gh", "release", "create", tag, str(artifact), "--draft", "--target", commit,
                            "--title", f"应用内发布请求 {commit[:8]}", "--notes", "由签名机处理。", "-R", REPO],
                           check=True)
    print(f"已提交发版请求。处理状态在 https://github.com/{REPO}/commit/{commit} 的 ota-release 检查中显示。")


if __name__ == "__main__":
    main()
