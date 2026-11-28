"""Exercise an installed launcher with an empty, isolated data directory."""
import argparse
from datetime import datetime, timezone
from http.cookiejar import CookieJar
import json
import os
from pathlib import Path
import socket
import subprocess
import sys
import tempfile
import time
from urllib.request import build_opener, HTTPCookieProcessor, ProxyHandler, Request

def check(executable, cli_timeout=35, shortcut=None):
    with tempfile.TemporaryDirectory(prefix="woke-accept-") as tmp, socket.socket() as occupied:
        occupied.bind(("127.0.0.1", 0))
        occupied.listen()
        unavailable = occupied.getsockname()[1]
        env = {**os.environ, "WOKE_DATA_DIR": tmp, "WOKE_WEB_PORT": str(unavailable)}
        def cli(*args):
            subprocess.run([str(executable), "web", *args], env=env, check=True, timeout=cli_timeout)
        def open_session():
            instance = json.loads((Path(tmp) / "instance.json").read_text(encoding="utf-8"))
            assert instance["port"] != unavailable
            origin = "http://127.0.0.1:" + str(instance["port"])
            client = build_opener(ProxyHandler({}), HTTPCookieProcessor(CookieJar()))
            with client.open(Request(origin + "/control/open", data=b"", headers={"X-Woke-Control": instance["secret"]}), timeout=5) as r:
                ticket = json.load(r)["ticket"]
            with client.open(origin + "/launch?ticket=" + ticket, timeout=5) as r:
                assert r.url == origin + "/" and 'lang="zh-CN"' in r.read().decode()
            def api(path, body=None):
                req = Request(origin+"/api/"+path, data=None if body is None else json.dumps(body).encode(),
                              headers={"Content-Type":"application/json","Origin":origin})
                with client.open(req, timeout=15) as r:
                    return r.read() if path.endswith(".ics") else json.load(r)
            return api
        def stop():
            cli("stop")
            for _ in range(100):
                if not (Path(tmp) / "instance.json").exists():
                    return
                time.sleep(0.05)
            raise AssertionError("服务未退出")
        try:
            if shortcut is None:
                cli("start", "--no-open")
            else:
                # Use the Windows shell as the Start menu does, including for localized link names.
                subprocess.run([sys.executable, "-c",
                                "import os, sys; os.startfile(sys.argv[1], arguments='web start --no-open')",
                                str(shortcut)], env=env, check=True, timeout=cli_timeout)
                for _ in range(cli_timeout * 10):
                    if (Path(tmp) / "instance.json").exists():
                        break
                    time.sleep(.1)
                else:
                    raise AssertionError("从开始菜单启动后未找到本机服务")
            cli("status")
            call = open_session()
            assert call("health")["ready"] and not call("state")["events"]
            preview = call("preview", {"text":"明天下午三点提交自动测试报告"})
            assert len(preview) == 1
            for count in [1, 0]:
                assert call("import", {"rows":preview})["added"] == count
            event = call("event", {"title":"验收 · 每周例会","kind":"活动","repeat":"weekly",
                                   "start":"2026-11-23T09:00","minutes":60, "location":"合成教室"})
            call("mark", {"id":event["id"],"date":"2026-11-30","state":"skip"})
            cli("start", "--no-open")
            assert len(open_session()("state")["events"]) == 2
            uid = ("UID:"+event["id"]+"@woke.local").encode()
            data = call("calendar.ics")
            start_utc = datetime.fromisoformat("2026-11-23T09:00:00+08:00").astimezone(timezone.utc)
            assert uid in data and start_utc.strftime("DTSTART:%Y%m%dT%H%M%SZ").encode() in data
            assert b"EXDATE:20261130T010000Z" in data and b"DTEND:20261123T020000Z" in data
            backup = call("backup")
            stop()
            cli("start", "--no-open")
            call = open_session()
            assert len(call("state")["events"]) == 2
            call("delete", {"id":event["id"]})
            assert call("restore", backup)["count"] == 2
            assert uid in call("calendar.ics")
            print("通过：端口占用、启动票据、重复打开、文字预览、判重、重复例外、导出、重启、恢复")
        finally:
            stop()

if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("launcher", type=Path, help="传入解包或安装后的蜗壳日程可执行程序")
    parser.add_argument("--cli-timeout", type=int, default=35, help="允许源码启动器等待 Gradle 构建的秒数")
    parser.add_argument("--shortcut", type=Path, help="从 Windows 开始菜单快捷方式首次启动")
    args = parser.parse_args()
    check(args.launcher.resolve(), args.cli_timeout, args.shortcut)
