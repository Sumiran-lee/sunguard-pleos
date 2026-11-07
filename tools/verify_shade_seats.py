"""End-to-end SDK audit using the vendor console's local sensor-injection API."""
import json
import pathlib
import socket
import subprocess
import sys
import threading
import time
import urllib.parse
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parents[1]
OUT = ROOT / 'design-previews' / 'shade-audit'
OUT.mkdir(exist_ok=True)
ADB = 'C:/Users/user/AppData/Local/Android/Sdk/platform-tools/adb.exe'
BASE = 'http://127.0.0.1:8088'
stop = threading.Event()
results = []
seats = {'driver': 'DRIVER', 'passenger': 'PASSENGER', 'rear_left': 'REAR_LEFT', 'rear_right': 'REAR_RIGHT'}

def request(path, method='GET'):
    with urllib.request.urlopen(urllib.request.Request(BASE + path, method=method), timeout=10) as response:
        return json.load(response)

def adb(*args):
    result = subprocess.run([ADB, '-s', 'emulator-5554', *args], capture_output=True, timeout=25)
    try:
        text = result.stdout.decode('utf-8')
    except UnicodeDecodeError:
        text = result.stdout.decode('cp949', errors='replace')
    if result.returncode:
        raise RuntimeError(text + result.stderr.decode('utf-8', errors='replace'))
    return text

def heartbeat():
    while not stop.is_set():
        try:
            request('/browser/session?client=shade-seat-audit', 'POST')
        except Exception as exc:
            print('HEARTBEAT ERROR:', exc, flush=True)
        stop.wait(0.8)

def launch(activity):
    adb('shell', 'am', 'force-stop', '--user', '10', 'com.example.hyundai_sun')
    print(adb('shell', 'am', 'start', '--user', '10', '-n', 'com.example.hyundai_sun/.' + activity), flush=True)
    time.sleep(2)
    return adb('shell', 'pidof', 'com.example.hyundai_sun').strip().split()[0]

def capture(name):
    adb('shell', 'screencap', '-p', '/data/local/tmp/shade-audit.png')
    adb('pull', '/data/local/tmp/shade-audit.png', str(OUT / name))

def relay_snapshot():
    data = b''
    with socket.create_connection(('127.0.0.1', 19000), timeout=3) as connection:
        connection.settimeout(0.5)
        try:
            while True:
                chunk = connection.recv(65536)
                if not chunk:
                    break
                data += chunk
        except socket.timeout:
            pass
    return dict(line.split('=', 1) for line in data.decode().splitlines() if '=' in line and line.startswith(('occupied.', 'belted.', 'gear=')))

def set_seat(area, value):
    path = '/vehicle/seat?' + urllib.parse.urlencode({'kind': 'occupied', 'area': area, 'value': str(value).lower()})
    request(path, 'PUT')

def assert_pattern(label, pattern, screenshot=None):
    for area, value in pattern.items():
        set_seat(area, value)
    deadline = time.monotonic() + 15
    last = {}
    while time.monotonic() < deadline:
        last = relay_snapshot()
        if all(last.get('occupied.' + seats[area]) == str(value).lower() for area, value in pattern.items()):
            break
        time.sleep(0.5)
    passed = all(last.get('occupied.' + seats[area]) == str(value).lower() for area, value in pattern.items())
    entry = {'case': label, 'passed': passed, 'console_input': pattern, 'sdk_app_state': last,
             'console_actual': request('/vehicle/state')['seat']['occupied']}
    results.append(entry)
    print(json.dumps(entry, ensure_ascii=False), flush=True)
    if screenshot:
        # Keep the same MainActivity/RelayServer instance; a fresh launch would
        # capture its loading frame and create a second relay owner.
        time.sleep(3)
        capture(screenshot)

thread = threading.Thread(target=heartbeat, daemon=True)
thread.start()
original = None
try:
    time.sleep(2)
    initial = request('/vehicle/state')
    original = initial['seat']['occupied'].copy()
    (OUT / 'audit-active-state.json').write_text(json.dumps(initial, indent=2), encoding='utf-8')
    if '--seats-only' not in sys.argv:
        pid = launch('ShadeAuditActivity')
        deadline = time.monotonic() + 35
        while time.monotonic() < deadline:
            shade_log = adb('logcat', '-d', '--pid=' + pid, '-s', 'ShadeAudit')
            if '검증 호출 완료' in shade_log:
                break
            time.sleep(2)
        print(shade_log, flush=True)
        (OUT / 'smart-glass-roof-log.txt').write_text(shade_log, encoding='utf-8')
        capture('smart-glass-roof.png')
    pid = launch('MainActivity')
    adb('forward', 'tcp:19000', 'tcp:9000')
    # Cold starts may spend tens of seconds loading navigation before the main-thread
    # state store delivers its first SDK values. Do not treat that as a sensor result.
    ready_deadline = time.monotonic() + 60
    while True:
        try:
            ready = relay_snapshot()
        except (ConnectionError, OSError):
            ready = {}
        if all('occupied.' + name in ready for name in seats.values()):
            print('SDK seat state ready', flush=True)
            break
        if time.monotonic() >= ready_deadline:
            raise RuntimeError('SDK initial seat values unavailable after 60 seconds')
        time.sleep(1)
    empty = dict.fromkeys(seats, False)
    assert_pattern('all empty', empty, 'seat-none.png')
    for area in seats:
        assert_pattern(area + ' occupied', {**empty, area: True})
        assert_pattern(area + ' empty', empty)
    assert_pattern('driver + rear right', {**empty, 'driver': True, 'rear_right': True}, 'seat-driver-rear-right.png')
    assert_pattern('passenger + rear left', {**empty, 'passenger': True, 'rear_left': True}, 'seat-passenger-rear-left.png')
    log = adb('logcat', '-d', '--pid=' + pid, '-s', 'PleosVehicleSource')
    (OUT / 'seat-sdk-log.txt').write_text(log, encoding='utf-8')
finally:
    (OUT / 'seat-results.json').write_text(json.dumps(results, indent=2, ensure_ascii=False), encoding='utf-8')
    if original is not None:
        for area in seats:
            try:
                set_seat(area, original[area])
            except Exception as exc:
                print('RESTORE ERROR:', area, exc, flush=True)
    stop.set()
    thread.join(timeout=12)
    try:
        request('/browser/session?client=shade-seat-audit&closing=1', 'POST')
    except Exception:
        pass
print('SEAT CASES:', len(results), 'PASS:', sum(case['passed'] for case in results), flush=True)
