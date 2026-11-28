"""Assemble the native desktop package on its target OS and verify its bundled runtime."""
import argparse
import json
import os
from pathlib import Path
import platform
import plistlib
import shutil
import struct
import subprocess
import sys
import tarfile
import tempfile

ROOT = Path(__file__).resolve().parents[2]
MODULE = ROOT / "desktop/server"
MAIN = "cn.edu.ustc.scheduler.desktop.LauncherKt"
SCRIPTS = Path(__file__).resolve().parent
VERSION = json.loads((ROOT / "web/package.json").read_text())["version"]

def run(*args):
    subprocess.run([str(arg) for arg in args], cwd=ROOT, check=True)

def icon_file(system, scratch):
    png = ROOT / "docs/assets/launcher-icon.png"
    data = png.read_bytes()
    if system == "Windows":
        icon = scratch / "shell.ico"
        icon.write_bytes(struct.pack("<HHHBBBBHHII", 0, 1, 1, 0, 0, 0, 0, 1, 32, len(data), 22) + data)
    elif system == "Darwin":
        icon = scratch / "shell.icns"
        icon.write_bytes(b"icns" + struct.pack(">I", len(data)+16) + b"ic08" + struct.pack(">I", len(data)+8) + data)
    else:
        icon = png
    return icon

def build(output, release):
    system = platform.system()
    output.mkdir(parents=True, exist_ok=True)
    # On Windows the JDK native launcher must also find its own .cfg on non-Chinese systems.
    name = "蜗壳日程" if system == "Darwin" else "WokeScheduler"
    run(ROOT / ("gradlew.bat" if system == "Windows" else "gradlew"), ":desktop:server:installDist")
    libs = MODULE / "build/install/woke/lib"
    with tempfile.TemporaryDirectory(prefix="woke-package-") as scratch:
        scratch = Path(scratch)
        runtime = scratch / "runtime"
        icon = icon_file(system, scratch)
        modules = "java.se,jdk.httpserver,jdk.unsupported,jdk.crypto.ec,jdk.security.auth,jdk.charsets,jdk.xml.dom,jdk.zipfs,jdk.jsobject,jdk.localedata"
        run("jlink", "--add-modules", modules, "--no-header-files", "--no-man-pages", "--strip-debug", "--output", runtime)
        bundle_version = VERSION
        flags = ["--name", name, "--vendor", "蜗壳日程", "--icon", icon,
                 "--description", "蜗壳日程 · 本机周历与校园工作区", "--runtime-image", runtime,
                 "--input", libs, "--main-jar", "server.jar", "--main-class", MAIN]
        if system == "Darwin":
            # jpackage requires a positive bundle build number; Finder shows the product version.
            releases = json.loads((ROOT / "release/releases.json").read_text(encoding="utf-8"))
            bundle_version = str(next(r["versionCode"] for r in releases if r["versionName"] == VERSION))
            resources = scratch / "mac-resources"
            resources.mkdir()
            info = {
                "CFBundleExecutable": "DEPLOY_LAUNCHER_NAME",
                "CFBundleIconFile": "DEPLOY_ICON_FILE",
                "CFBundleIdentifier": "DEPLOY_BUNDLE_IDENTIFIER",
                "CFBundleName": "DEPLOY_BUNDLE_NAME",
                "CFBundleInfoDictionaryVersion": "6.0",
                "CFBundlePackageType": "APPL",
                "CFBundleDevelopmentRegion": "zh_CN",
                "CFBundleShortVersionString": VERSION,
                "CFBundleVersion": bundle_version,
                "LSApplicationCategoryType": "public.app-category.education",
                "NSHighResolutionCapable": True,
            }
            (resources / "Info.plist").write_bytes(plistlib.dumps(info))
            flags += ["--mac-package-identifier", "cn.edu.ustc.scheduler.desktop", "--resource-dir", resources]
            if release:
                flags += ["--mac-sign", "--mac-signing-key-user-name", os.environ["WOKE_MAC_SIGN_ID"]]
        app_args = ["--type", "app-image", "--dest", scratch, "--app-version", bundle_version, *flags]
        if system == "Windows":
            # Keep Chinese launcher names and paths out of the JDK launcher's native code page.
            args_file = scratch / "app-image.args"
            args_file.write_text("\n".join('"' + str(arg).replace("\\", "\\\\").replace('"', '\\"') + '"'
                                           for arg in app_args), encoding="utf-8")
            subprocess.run(["jpackage", "@app-image.args"], cwd=scratch, check=True)
        else:
            run("jpackage", *app_args)
        image = scratch / (name + ".app" if system == "Darwin" else name)
        launcher = {"Linux": image/"bin"/name, "Windows": image/(name+".exe"), "Darwin": image/"Contents/MacOS"/name}[system]
        run(sys.executable, SCRIPTS / "check.py", launcher)
        if system == "Linux":
            start = image / "蜗壳日程.sh"
            start.write_text('#!/bin/sh\ncd "$(dirname "$0")" || exit 1\nexec ./bin/WokeScheduler "$@"\n')
            start.chmod(0o755)
            archive = output / f"WokeScheduler-{VERSION}-linux-{platform.machine()}.tar.gz"
            with tarfile.open(archive, "w:gz") as file:
                file.add(image, arcname=name)
            print(archive)
        elif system == "Darwin":
            helper = scratch / "卸载前管理个人数据.command"
            helper.write_text('#!/bin/sh\nexec "/Applications/蜗壳日程.app/Contents/MacOS/蜗壳日程" uninstall-data\n')
            helper.chmod(0o755)
            info = plistlib.loads((image / "Contents/Info.plist").read_bytes())
            assert info["CFBundleShortVersionString"] == VERSION and info["CFBundleVersion"] == bundle_version
            run("jpackage", "--type", "dmg", "--name", name, "--app-image", image, "--app-version", bundle_version,
                "--mac-dmg-content", helper, "--dest", scratch)
            (scratch / f"{name}-{bundle_version}.dmg").replace(output / f"WokeScheduler-{VERSION}-macos-{platform.machine()}.dmg")
        elif system == "Windows":
            installer = output / f"WokeScheduler-{VERSION}-windows-{platform.machine()}.exe"
            makensis = shutil.which("makensis") or str(Path(os.environ["ProgramFiles(x86)"]) / "NSIS/makensis.exe")
            def sign(file):
                run("signtool", "sign", "/sha1", os.environ["WOKE_WIN_CERT_SHA1"], "/fd", "SHA256",
                    "/tr", os.environ["WOKE_TIMESTAMP_URL"], "/td", "SHA256", file)
            if release:
                sign(launcher)
            run(makensis, "/INPUTCHARSET", "UTF8", "/DVERSION="+VERSION, "/DAPPIMAGE="+str(image),
                "/DINSTALLER="+str(installer), "/DICON="+str(icon), SCRIPTS/"windows.nsi")
            if release:
                sign(installer)
            print(installer)

if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, default=MODULE / "build/packages")
    parser.add_argument("--release", action="store_true", help="使用本机证书签名 Windows / macOS 发布包")
    args = parser.parse_args()
    build(args.output.resolve(), args.release)
