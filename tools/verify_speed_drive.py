"""Real emulator controls -> AAOS speed -> relay -> tablet map. Records native MP4.

Run drive_console.py and connect_vehicle.ps1 first. Tablet must be unlocked.
No direct injection into the app and no automatic app start-button intents.
"""
import json
import pathlib
import re
import subprocess
import sys
import time
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parents[1]
OUT = ROOT / 'design-previews/drive'
OUT.mkdir(exist_ok=True)
ADB = 'C:/Users/user/AppData/Local/Android/Sdk/platform-tools/adb.exe'
PHONE = sys.argv[1]
EMU = 'emulator-5554'
PACKAGE = 'com.example.hyundai_sun'
results = []
timeline = []
recording = None
recording_pid = None
video_start = None


def adb(serial, *args):
    p = subprocess.run([ADB, '-s', serial, *args], capture_output=True, timeout=35, check=True)
    return p.stdout.decode('utf-8', errors='replace')


def speed(kph):
    with urllib.request.urlopen(urllib.request.Request(f'http://127.0.0.1:8766/speed?value={kph}', method='POST'), timeout=25) as response:
        result = json.load(response)
    if video_start:
        timeline.append({'video_second': round(time.monotonic() - video_start, 2), 'input_kph': kph})
    return result


def sample():
    log = adb(PHONE, 'logcat', '-d', '-s', 'SpeedDrive:I', '-v', 'raw')
    lines = [line for line in log.splitlines() if line.startswith('drive ')]
    if not lines:
        raise RuntimeError('No SpeedDrive log. Use the current debug APK, unlocked and foreground.')
    values = dict(re.findall(r'(\w+)=([^ ]+)', lines[-1]))
    values['distanceM'] = float(values['distanceM'])
    values['speedKph'] = None if values['speedKph'] == 'null' else float(values['speedKph'])
    return values


def wait_for(predicate, timeout=30):
    until = time.monotonic() + timeout
    while time.monotonic() < until:
        s = sample()
        if predicate(s):
            return s
        time.sleep(0.4)
    raise AssertionError(f'UI condition not reached: {s}')


def check(case, passed, **evidence):
    result = dict(case=case, passed=bool(passed), **evidence)
    results.append(result)
    print(json.dumps(result, ensure_ascii=False), flush=True)
    if not passed:
        raise AssertionError(case)


def screenshot(name):
    (OUT / name).write_bytes(subprocess.check_output([ADB, '-s', PHONE, 'exec-out', 'screencap', '-p'], timeout=25))


def tap_start():
    # Existing bottom-left button, verified from the real 2560x1600 tablet screenshot.
    adb(PHONE, 'shell', 'input', 'tap', '350', '1380')


def stop_recording():
    global recording
    if recording:
        if recording.poll() is None and recording_pid:
            adb(PHONE, 'shell', 'kill', '-2', recording_pid)
        recording.communicate(timeout=25)
        recording = None
        adb(PHONE, 'pull', '/sdcard/yeouido-speed-drive.mp4', str(OUT / 'yeouido-speed-drive-original.mp4'))


try:
    adb(PHONE, 'shell', 'am', 'force-stop', PACKAGE)
    adb(PHONE, 'shell', 'am', 'start', '-n', PACKAGE + '/.MainActivity')
    speed(0)
    initial = wait_for(lambda s: s['fresh'] == 'true' and s['speedKph'] == 0 and s['playing'] == 'false' and s['speedMode'] == 'false' and s['distanceM'] == 0, timeout=120)
    check('waiting-before-start', initial['playing'] == 'false' and initial['distanceM'] == 0, state=initial)
    adb(EMU, 'shell', 'input', 'keyevent', 'KEYCODE_HOME')
    time.sleep(3)
    background = sample()
    check('vehicle-data-continues-with-emulator-screen-closed', background['fresh'] == 'true', state=background)
    screenshot('tablet-ready.png')
    recording = subprocess.Popen([ADB, '-s', PHONE, 'shell', 'screenrecord', '--size', '1920x1200', '--bit-rate', '4000000', '--time-limit', '180', '/sdcard/yeouido-speed-drive.mp4'], stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    video_start = time.monotonic()
    time.sleep(1)
    recording_pid = adb(PHONE, 'shell', 'pidof', 'screenrecord').strip()
    if not recording_pid.isdigit():
        raise RuntimeError('Expected exactly one native screenrecord process.')
    time.sleep(1)
    tap_start()
    started = wait_for(lambda s: s['playing'] == 'true' and s['speedMode'] == 'true')
    time.sleep(2)
    check('start-button-zero-speed-stays-stopped', sample()['distanceM'] == 0, state=started)

    segments = []
    for kph, seconds in [(20, 8), (60, 10)]:
        speed(kph)
        before = wait_for(lambda s: s['fresh'] == 'true' and abs((s['speedKph'] or 0) - kph) < 0.1)
        start = time.monotonic()
        time.sleep(seconds)
        after = sample()
        elapsed = time.monotonic() - start
        meters = after['distanceM'] - before['distanceM']
        expected = kph / 3.6 * elapsed
        check(f'speed-{kph}-moves-proportionally', expected * 0.75 <= meters <= expected * 1.25,
              elapsed_seconds=elapsed, moved_m=meters, expected_m=expected, state=after)
        segments.append(meters / elapsed)
        screenshot(f'tablet-speed-{kph}.png')
    check('60-is-faster-than-20', segments[1] > segments[0] * 2.3, measured_mps=segments)

    speed(0)
    stopped = wait_for(lambda s: s['fresh'] == 'true' and s['speedKph'] == 0)
    time.sleep(4)
    after = sample()
    check('zero-speed-stops-map', abs(after['distanceM'] - stopped['distanceM']) < 0.1, before=stopped, after=after)
    screenshot('tablet-stopped.png')

    speed(40)
    resumed = wait_for(lambda s: s['fresh'] == 'true' and abs((s['speedKph'] or 0) - 40) < 0.1)
    time.sleep(10)
    after = sample()
    check('speed-resumes-from-same-place', after['distanceM'] > resumed['distanceM'] + 70, before=resumed, after=after)
    screenshot('tablet-driving.png')
    stop_recording()

    tap_start()
    paused = wait_for(lambda s: s['playing'] == 'false')
    time.sleep(3)
    after = sample()
    check('button-pauses-even-with-positive-speed', abs(after['distanceM'] - paused['distanceM']) < 0.1, before=paused, after=after)
    tap_start()
    wait_for(lambda s: s['playing'] == 'true')
    time.sleep(2)

    adb(EMU, 'shell', 'am', 'force-stop', '--user', '10', PACKAGE)
    lost = wait_for(lambda s: s['fresh'] == 'false')
    time.sleep(3)
    after = sample()
    check('relay-disconnect-stops-map', abs(after['distanceM'] - lost['distanceM']) < 0.1, before=lost, after=after)
    screenshot('tablet-disconnected.png')
    adb(EMU, 'shell', 'am', 'start', '--user', '10', '-n', PACKAGE + '/.VehicleBridgeActivity')
    reconnected = wait_for(lambda s: s['fresh'] == 'true' and abs((s['speedKph'] or 0) - 40) < 0.1, timeout=65)
    time.sleep(3)
    after = sample()
    check('relay-reconnect-resumes-map', after['distanceM'] > reconnected['distanceM'] + 10, before=reconnected, after=after)
finally:
    try:
        speed(0)
    except Exception as e:
        print('Cleanup speed input:', str(e), flush=True)
    stop_recording()
    (OUT / 'speed-results.json').write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding='utf-8')
    (OUT / 'video-timeline.json').write_text(json.dumps(timeline, ensure_ascii=False, indent=2), encoding='utf-8')
    log = adb(PHONE, 'logcat', '-d', '-s', 'SpeedDrive:I', '-v', 'time')
    (OUT / 'tablet-drive-log.txt').write_text(log, encoding='utf-8')
    sdk_log = adb(EMU, 'logcat', '-d', '-s', 'CarSpeedSource:I', '-v', 'time')
    (OUT / 'emulator-speed-log.txt').write_text(sdk_log, encoding='utf-8')
print(f'{sum(r["passed"] for r in results)}/{len(results)} passed', flush=True)
