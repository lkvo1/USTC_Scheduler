"""Assemble the native desktop package on its target OS and verify its bundled runtime."""
import argparse
import json
import os
from pathlib import Path
import platform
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
    name = "WokeScheduler" if system == "Linux" else "蜗壳日程"
    run(ROOT / ("gradlew.bat" if system == "Windows" else "gradlew"), ":desktop:server:installDist")
    libs = MODULE / "build/install/woke/lib"
    with tempfile.TemporaryDirectory(prefix="woke-package-") as scratch:
        scratch = Path(scratch)
        runtime = scratch / "runtime"
        icon = icon_file(system, scratch)
        modules = "java.se,jdk.httpserver,jdk.unsupported,jdk.crypto.ec,jdk.security.auth,jdk.charsets,jdk.xml.dom,jdk.zipfs,jdk.jsobject,jdk.localedata"
        run("jlink", "--add-modules", modules, "--no-header-files", "--no-man-pages", "--strip-debug", "--output", runtime)
        flags = ["--name", name, "--app-version", VERSION, "--vendor", "蜗壳日程", "--icon", icon,
                 "--description", "蜗壳日程 · 本机周历与校园工作区", "--runtime-image", runtime,
                 "--input", libs, "--main-jar", "server.jar", "--main-class", MAIN]
        if system == "Darwin":
            flags += ["--mac-package-identifier", "cn.edu.ustc.scheduler.desktop"]
            if release:
                flags += ["--mac-sign", "--mac-signing-key-user-name", os.environ["WOKE_MAC_SIGN_ID"]]
        run("jpackage", "--type", "app-image", "--dest", scratch, *flags)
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
            run("jpackage", "--type", "dmg", "--name", name, "--app-image", image, "--app-version", VERSION,
                "--mac-dmg-content", helper, "--dest", output)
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
