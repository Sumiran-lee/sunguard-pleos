"""Record existing start screen -> separate navigation Activity -> real-speed 3D drive."""
import json
import pathlib
import re
import subprocess
import sys
import time
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parents[1]
OUT = ROOT / 'design-previews/navigation-drive'
OUT.mkdir(exist_ok=True)
ADB = 'C:/Users/user/AppData/Local/Android/Sdk/platform-tools/adb.exe'
PHONE = sys.argv[1]
results = []
record = None
record_pid = None


def adb(*args):
    return subprocess.check_output([ADB, '-s', PHONE, *args], timeout=35).decode('utf-8', errors='replace')


def speed(value):
    with urllib.request.urlopen(urllib.request.Request(f'http://127.0.0.1:8766/speed?value={value}', method='POST'), timeout=25) as r:
        return json.load(r)


def screenshot(name):
    (OUT / name).write_bytes(subprocess.check_output([ADB, '-s', PHONE, 'exec-out', 'screencap', '-p'], timeout=25))


def state():
    text = adb('logcat', '-d', '--pid=' + pid, '-s', 'NavigationDrive:I', '-v', 'raw')
    lines = [line for line in text.splitlines() if line.startswith('fresh=')]
    if not lines:
        return None
    row = dict(re.findall(r'(\w+)=([^ ]+)', lines[-1]))
    row['distanceM'] = float(row['distanceM'])
    row['speedKph'] = None if row['speedKph'] == 'null' else float(row['speedKph'])
    return row


def wait(predicate, timeout=45):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        row = state()
        if row and predicate(row):
            return row
        time.sleep(0.5)
    raise AssertionError(f'Navigation state timeout: {row}')


try:
    speed(0)
    time.sleep(2)
    pid = adb('shell', 'pidof', 'com.example.hyundai_sun').strip()
    screenshot('before-start.png')
    record = subprocess.Popen([ADB, '-s', PHONE, 'shell', 'screenrecord', '--size', '1920x1200', '--bit-rate', '4000000', '--time-limit', '120', '/sdcard/navigation-terrain-demo.mp4'], stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    time.sleep(1)
    record_pid = adb('shell', 'pidof', 'screenrecord').strip()
    adb('shell', 'input', 'tap', '350', '1380')
    stationary = wait(lambda s: s['fresh'] == 'true' and s['speedKph'] == 0)
    activities = adb('shell', 'dumpsys', 'activity', 'activities')
    (OUT / 'activity-transition.txt').write_text(activities, encoding='utf-8')
    resumed = [line for line in activities.splitlines() if 'ResumedActivity' in line or 'Resumed:' in line]
    assert any('.DrivingActivity' in line for line in resumed), resumed
    results.append(dict(case='existing-button-opens-separate-navigation-screen', passed=True, state=stationary))
    print(json.dumps(results[-1]), flush=True)
    screenshot('new-navigation-screen.png')
    speed(60)
    moving = wait(lambda s: s['fresh'] == 'true' and (s['speedKph'] or 0) > 59 and s['distanceM'] > 1)
    time.sleep(8)
    screenshot('terrain-driving.png')
    after = state()
    assert after['distanceM'] > moving['distanceM'] + 40
    results.append(dict(case='real-speed-moves-2d-map-and-3d-terrain', passed=True, before=moving, after=after))
    print(json.dumps(results[-1]), flush=True)
    time.sleep(6)
    speed(0)
    stopped = wait(lambda s: s['fresh'] == 'true' and s['speedKph'] == 0)
    time.sleep(3)
    after = state()
    assert abs(after['distanceM'] - stopped['distanceM']) < 0.1
    results.append(dict(case='zero-speed-stops-both-views', passed=True, before=stopped, after=after))
    print(json.dumps(results[-1]), flush=True)
    screenshot('navigation-stopped.png')
finally:
    try:
        speed(0)
    except Exception as e:
        print('Stop input:', str(e), flush=True)
    if record:
        if record.poll() is None and record_pid and record_pid.isdigit():
            adb('shell', 'kill', '-2', record_pid)
        record.communicate(timeout=25)
        adb('pull', '/sdcard/navigation-terrain-demo.mp4', str(OUT / 'navigation-terrain-original.mp4'))
    (OUT / 'results.json').write_text(json.dumps(results, indent=2, ensure_ascii=False), encoding='utf-8')
    print('Saved actual navigation video', flush=True)
