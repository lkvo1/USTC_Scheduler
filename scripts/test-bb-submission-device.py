"""Exercise the in-app student form and Android document picker against a local BB fixture."""
import argparse
import os
import re
import shlex
import subprocess
import tempfile
import threading
import time
import uuid
from email.parser import BytesParser
from email.policy import default
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from xml.etree.ElementTree import fromstring

PORT = 18769
FORM = b"""<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
<style>label,input,textarea,button{display:block;margin:16px;font:20px sans-serif}textarea{width:85%}</style>
<form action="/webapps/assignment/submit" method="post" enctype="multipart/form-data">
<input type="hidden" name="attempt" value="local-active-attempt">
<label for="answer">Answer</label><textarea id="answer" name="answer" aria-label="Assignment text"></textarea>
<label for="attachment">Choose attachment</label><input type="file" id="attachment" name="attachment" multiple>
<button type="submit">Submit assignment</button></form>"""


class Fixture(BaseHTTPRequestHandler):
    posts = []

    def log_message(self, *args):
        pass

    def reply(self, data, status=200):
        self.send_response(status)
        self.send_header("Content-Type", "text/html;charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        self.reply(FORM if self.path.startswith("/webapps/assignment/") else b"")

    def do_POST(self):
        assert self.path == "/webapps/assignment/submit"
        raw = self.rfile.read(int(self.headers["Content-Length"]))
        parts = BytesParser(policy=default).parsebytes(
            ("Content-Type: " + self.headers["Content-Type"] + "\r\n\r\n").encode() + raw)
        fields = [(p.get_param("name", header="content-disposition"), p.get_filename(), p.get_payload(decode=True))
                  for p in parts.iter_parts()]
        self.posts.append(fields)
        self.reply(b'<meta name="viewport" content="width=device-width"><h1>Submission received</h1>')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("-s", "--serial", required=True)
    parser.add_argument("--adb", default=os.environ.get("ADB", "adb"))
    args = parser.parse_args()
    prefix = [args.adb, "-s", args.serial]
    def adb(*cmd):
        return subprocess.check_output(prefix + list(cmd), timeout=40).decode(errors="replace")

    def shell(*cmd):
        return adb("shell", shlex.join(cmd)).strip()

    ui_path = "/data/local/tmp/bb-form-" + uuid.uuid4().hex + ".xml"

    def nodes():
        for attempt in range(3):
            try:
                shell("uiautomator", "dump", ui_path)
                return [n.attrib for n in fromstring(adb("exec-out", "cat", ui_path)).iter("node")]
            except subprocess.CalledProcessError:
                # Android can restart UI automation while switching between the form and the picker.
                if attempt == 2:
                    raise
                time.sleep(1)

    def find(labels, edit=False):
        for n in nodes():
            if (edit and n["class"] == "android.widget.EditText") or any(
                label in (n.get("text"), n.get("content-desc")) for label in labels):
                return n
        return None

    def tap(*labels, edit=False):
        deadline = time.monotonic() + 12
        while time.monotonic() < deadline:
            n = find(labels, edit)
            if n:
                x, y, right, bottom = map(int, re.findall(r"\d+", n["bounds"]))
                shell("input", "tap", str((x + right) // 2), str((y + bottom) // 2))
                return
        visible = [n.get("text") or n.get("content-desc") for n in nodes()]
        raise AssertionError(f"Missing control {labels}; screen: {list(filter(None, visible))}")

    def launch():
        shell("am", "start", "-W", "--activity-clear-task", "-n", "cn.edu.ustc.scheduler/.BbFormFixtureActivity", "--el", "account", "0")

    marker = "bb-" + uuid.uuid4().hex[:12]
    filename = marker + ".txt"
    document = "/sdcard/Download/" + filename
    content = ("BB attachment " + marker).encode()
    with ThreadingHTTPServer(("127.0.0.1", PORT), Fixture) as server, tempfile.TemporaryDirectory() as temp:
        server.daemon_threads = True
        threading.Thread(target=server.serve_forever, daemon=True).start()
        local = Path(temp, filename)
        local.write_bytes(content)
        try:
            adb("reverse", f"tcp:{PORT}", f"tcp:{PORT}")
            adb("push", str(local), document)
            shell("am", "force-stop", "cn.edu.ustc.scheduler")
            launch()
            tap("Choose attachment")
            assert find(["Show roots", "显示根目录", "显示导航栏"]), "File picker did not open"
            shell("input", "keyevent", "4")
            assert not Fixture.posts
            print("PASS: cancelling the picker leaves the assignment unsubmitted", flush=True)
            tap("Assignment text", edit=True)
            shell("input", "text", marker)
            shell("input", "keyevent", "4")
            tap("Submit assignment")
            assert find(["Submission received"]) and len(Fixture.posts) == 1
            assert ("answer", None, marker.encode()) in Fixture.posts[0]
            print("PASS: text-only submission and server receipt", flush=True)

            # Start a fresh GET, as a student opening the assignment again would do.
            shell("am", "force-stop", "cn.edu.ustc.scheduler")
            launch()
            tap("Choose attachment")
            if not find([filename]):
                tap("Show roots", "显示根目录", "显示导航栏")
                tap("Downloads", "下载", "下载内容")
            tap(filename)
            # Multiple selection on some system pickers requires a separate Open button.
            open_labels = ("OPEN", "Open", "SELECT", "Select", "打开", "选择")
            if find(open_labels):
                tap(*open_labels)
            tap("Submit assignment")
            assert find(["Submission received"]) and len(Fixture.posts) == 2
            assert ("attachment", filename, content) in Fixture.posts[1], "selected file differs"
            assert all(("attempt", None, b"local-active-attempt") in fields for fields in Fixture.posts)
            print("PASS: selected file bytes, BB attempt field and receipt; one POST per submission", flush=True)
        finally:
            shell("rm", "-f", document, ui_path)
            adb("reverse", "--remove", f"tcp:{PORT}")
            server.shutdown()


if __name__ == "__main__":
    main()
