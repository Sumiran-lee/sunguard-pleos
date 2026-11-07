"""Verify emulator -> real SDK -> existing relay -> tablet UI, without tapping seats."""
import json
import pathlib
import subprocess
import sys
import threading
import time
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parents[1]
OUT = ROOT / 'design-previews' / 'seat-relay'
OUT.mkdir(exist_ok=True)
ADB = 'C:/Users/user/AppData/Local/Android/Sdk/platform-tools/adb.exe'
PHONE = sys.argv[1]
EMU = 'emulator-5554'
BASE = 'http://127.0.0.1:8088'
stop = threading.Event()
results = []
names = {'driver': '운전자', 'passenger': '동승자', 'rear_left': '2열 좌', 'rear_right': '2열 우'}

def adb(serial, *args, check=True):
    p = subprocess.run([ADB, '-s', serial, *args], capture_output=True, timeout=35)
    try:
        text = p.stdout.decode('utf-8')
    except UnicodeDecodeError:
        text = p.stdout.decode('cp949', errors='replace')
    if check and p.returncode:
        raise RuntimeError(text + p.stderr.decode('utf-8', errors='replace'))
    return text

def api(path, method='GET'):
    with urllib.request.urlopen(urllib.request.Request(BASE + path, method=method), timeout=10) as r:
        return json.load(r)

def heartbeat():
    while not stop.is_set():
        try:
            api('/browser/session?client=seat-relay-test', 'POST')
        except Exception as e:
            print('Heartbeat:', e, flush=True)
        stop.wait(0.8)

def ui():
    adb(PHONE, 'shell', 'uiautomator', 'dump', '--compressed', '/data/local/tmp/seat-relay.xml')
    xml = adb(PHONE, 'shell', 'cat', '/data/local/tmp/seat-relay.xml')
    root = ET.fromstring(xml)
    status = next((n.get('text', '') for n in root.iter('node') if n.get('resource-id', '').endswith('/vehicleConnection')), '')
    description = next((n.get('content-desc', '') for n in root.iter('node') if '운전자 ' in n.get('content-desc', '') and '동승자 ' in n.get('content-desc', '')), '')
    return status, description, xml

def wait_ui(label, predicate, timeout=75):
    deadline = time.monotonic() + timeout
    while True:
        status, description, xml = ui()
        if predicate(status, description):
            entry = {'case': label, 'passed': True, 'status': status, 'seat_description': description}
            results.append(entry)
            print(json.dumps(entry, ensure_ascii=False), flush=True)
            (OUT / (label + '.xml')).write_text(xml, encoding='utf-8')
            return
        if time.monotonic() >= deadline:
            results.append({'case': label, 'passed': False, 'status': status, 'seat_description': description})
            raise AssertionError(label + ': ' + status + ' / ' + description)
        time.sleep(1)

def capture(serial, name):
    adb(serial, 'shell', 'screencap', '-p', '/data/local/tmp/seat-relay.png')
    adb(serial, 'pull', '/data/local/tmp/seat-relay.png', str(OUT / name))

def set_pattern(pattern):
    for area, value in pattern.items():
        api('/vehicle/seat?' + urllib.parse.urlencode({'kind': 'occupied', 'area': area, 'value': str(value).lower()}), 'PUT')

def matches(description, pattern):
    parts = description.split(', ')
    for area, occupied in pattern.items():
        part = next((p for p in parts if p.startswith(names[area] + ' ')), None)
        if part is None or ('빈 좌석' not in part) != occupied:
            return False
    return True

thread = None
try:
    adb(EMU, 'forward', 'tcp:9000', 'tcp:9000')
    adb(EMU, 'forward', 'tcp:8088', 'tcp:8088')
    adb(PHONE, 'reverse', '--remove', 'tcp:9000', check=False)
    adb(PHONE, 'shell', 'am', 'force-stop', 'com.example.hyundai_sun')
    adb(PHONE, 'shell', 'am', 'start', '-n', 'com.example.hyundai_sun/.MainActivity')
    wait_ui('waiting', lambda s, d: s == '탑승 정보 연결 대기')
    capture(PHONE, 'tablet-waiting.png')
    adb(PHONE, 'reverse', 'tcp:9000', 'tcp:9000')
    adb(EMU, 'shell', 'am', 'start', '--user', '10', '-f', '0x00020000', '-n', 'com.example.hyundai_sun/.MainActivity')
    thread = threading.Thread(target=heartbeat, daemon=True)
    thread.start()
    wait_ui('connected', lambda s, d: s == '탑승 정보 실시간 연결')
    a = {'driver': True, 'passenger': False, 'rear_left': False, 'rear_right': True}
    b = {'driver': False, 'passenger': True, 'rear_left': True, 'rear_right': False}
    for label, pattern in [('driver-rear-right', a), ('passenger-rear-left', b)]:
        set_pattern(pattern)
        wait_ui(label, lambda s, d: s == '탑승 정보 실시간 연결' and matches(d, pattern))
        capture(PHONE, 'tablet-' + label + '.png')
        capture(EMU, 'emulator-' + label + '.png')
    adb(EMU, 'shell', 'am', 'force-stop', '--user', '10', 'com.example.hyundai_sun')
    wait_ui('disconnected', lambda s, d: s == '연결 끊김 · 마지막 탑승 정보' and matches(d, b))
    capture(PHONE, 'tablet-disconnected.png')
    adb(EMU, 'shell', 'am', 'start', '--user', '10', '-n', 'com.example.hyundai_sun/.MainActivity')
    set_pattern(a)
    wait_ui('reconnected', lambda s, d: s == '탑승 정보 실시간 연결' and matches(d, a))
    capture(PHONE, 'tablet-connected-final.png')
finally:
    stop.set()
    if thread:
        thread.join(timeout=12)
        try:
            api('/browser/session?client=seat-relay-test&closing=1', 'POST')
        except Exception:
            pass
    (OUT / 'results.json').write_text(json.dumps(results, indent=2, ensure_ascii=False), encoding='utf-8')
print('RELAY TESTS:', len(results), 'PASS:', sum(r['passed'] for r in results), flush=True)
