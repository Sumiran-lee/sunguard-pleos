"""Exercise the app's real SDK probe while keeping Pleos's local test simulator active."""
import json
import pathlib
import subprocess
import threading
import time
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parents[1]
OUT = ROOT / 'design-previews' / 'shade-audit'
OUT.mkdir(exist_ok=True)
ADB = 'C:/Users/user/AppData/Local/Android/Sdk/platform-tools/adb.exe'
BASE = 'http://127.0.0.1:8088'
stop = threading.Event()

def request(path, method='GET'):
    with urllib.request.urlopen(urllib.request.Request(BASE + path, method=method), timeout=10) as response:
        return json.load(response)

def adb(*args):
    return subprocess.run([ADB, '-s', 'emulator-5554', *args], capture_output=True, timeout=20).stdout.decode('utf-8', errors='replace')

def keep_alive():
    while not stop.is_set():
        try:
            request('/browser/session?client=sdk-audit', 'POST')
        except Exception as exc:
            print('HEARTBEAT ERROR:', exc, flush=True)
        stop.wait(0.8)

thread = threading.Thread(target=keep_alive, daemon=True)
thread.start()
try:
    time.sleep(2)
    (OUT / 'active-before.json').write_text(json.dumps(request('/vehicle/state'), indent=2), encoding='utf-8')
    adb('shell', 'am', 'force-stop', '--user', '10', 'com.example.hyundai_sun')
    print(adb('shell', 'am', 'start', '--user', '10', '-n', 'com.example.hyundai_sun/.BlindProbeActivity'), flush=True)
    time.sleep(2)
    pid = adb('shell', 'pidof', 'com.example.hyundai_sun').strip().split()[0]
    deadline = time.monotonic() + 75
    seen = ''
    while time.monotonic() < deadline:
        log = adb('logcat', '-d', '--pid=' + pid, '-s', 'BlindProbe')
        if log != seen:
            print(log[len(seen):], end='', flush=True)
            seen = log
        if '; DONE' in log or 'CHECK FAILED' in log:
            break
        time.sleep(2)
    (OUT / 'blinds-active-log.txt').write_text(seen, encoding='utf-8')
    (OUT / 'active-after.json').write_text(json.dumps(request('/vehicle/state'), indent=2), encoding='utf-8')
    adb('shell', 'screencap', '-p', '/data/local/tmp/shade-audit.png')
    print(adb('pull', '/data/local/tmp/shade-audit.png', str(OUT / 'blinds-active.png')), flush=True)
finally:
    stop.set()
    thread.join(timeout=12)
    try:
        request('/browser/session?client=sdk-audit&closing=1', 'POST')
    except Exception:
        pass
