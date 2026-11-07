"""Focused retest after separating Pleos SDK initialization from the speed event loop."""
import json
import pathlib
import re
import subprocess
import sys
import time
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parents[1]
OUT = ROOT / 'design-previews/drive'
ADB = 'C:/Users/user/AppData/Local/Android/Sdk/platform-tools/adb.exe'
PHONE = sys.argv[1]
EMU = 'emulator-5554'
PACKAGE = 'com.example.hyundai_sun'
results = []


def adb(device, *args):
    return subprocess.check_output([ADB, '-s', device, *args], timeout=35).decode('utf-8', errors='replace')


def speed(kph):
    with urllib.request.urlopen(urllib.request.Request(f'http://127.0.0.1:8766/speed?value={kph}', method='POST'), timeout=25) as r:
        return json.load(r)


def state():
    text = adb(PHONE, 'logcat', '-d', '--pid=' + phone_pid, '-s', 'SpeedDrive:I', '-v', 'raw')
    line = [line for line in text.splitlines() if line.startswith('drive ')][-1]
    s = dict(re.findall(r'(\w+)=([^ ]+)', line))
    s['distanceM'] = float(s['distanceM'])
    s['speedKph'] = None if s['speedKph'] == 'null' else float(s['speedKph'])
    return s


def wait(predicate, timeout=60):
    until = time.monotonic() + timeout
    while time.monotonic() < until:
        try:
            s = state()
            if predicate(s):
                return s
        except IndexError:
            pass
        time.sleep(0.4)
    raise AssertionError(f'Timeout, latest state: {s}')


def passed(name, **evidence):
    entry = dict(case=name, passed=True, **evidence)
    results.append(entry)
    print(json.dumps(entry), flush=True)


try:
    adb(PHONE, 'shell', 'am', 'force-stop', PACKAGE)
    adb(PHONE, 'shell', 'am', 'start', '-n', PACKAGE + '/.MainActivity')
    phone_pid = adb(PHONE, 'shell', 'pidof', PACKAGE).strip()
    speed(0)
    wait(lambda s: s['fresh'] == 'true' and s['speedKph'] == 0)
    passed('initial-speed-received-after-sdk-startup-fix')
    adb(PHONE, 'shell', 'input', 'tap', '350', '1380')
    wait(lambda s: s['playing'] == 'true')
    speed(40)
    moving = wait(lambda s: s['fresh'] == 'true' and (s['speedKph'] or 0) > 39 and s['distanceM'] > 3)
    passed('speed-40-moves-after-sdk-startup-fix', state=moving)
    adb(EMU, 'shell', 'am', 'force-stop', '--user', '10', PACKAGE)
    lost = wait(lambda s: s['fresh'] == 'false')
    time.sleep(2)
    assert abs(state()['distanceM'] - lost['distanceM']) < 0.1
    passed('disconnect-still-stops-after-sdk-startup-fix', state=lost)
    started = time.monotonic()
    adb(EMU, 'shell', 'am', 'start', '--user', '10', '-n', PACKAGE + '/.VehicleBridgeActivity')
    restored = wait(lambda s: s['fresh'] == 'true' and (s['speedKph'] or 0) > 39, timeout=60)
    time.sleep(2)
    after = state()
    assert after['distanceM'] > restored['distanceM'] + 3
    passed('relay-reconnect-resumes-map', recovery_seconds=time.monotonic() - started, before=restored, after=after)
except Exception as e:
    results.append(dict(case='focused-recovery-retest', passed=False, error=str(e)))
    print(str(e), flush=True)
    raise
finally:
    (OUT / 'recovery-retest-results.json').write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding='utf-8')
    try:
        speed(0)
    except Exception:
        pass
