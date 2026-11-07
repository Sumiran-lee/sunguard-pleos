"""Loopback-only speed controls for the official Pleos emulator HTTP console.

Only writes /vehicle/controls, not app state. Keep running during the demo.
Requires: adb -s emulator-5554 forward tcp:8088 tcp:8088
"""
import json
import http.client
import threading
import time
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

BASE = 'http://127.0.0.1:8088'
stop = threading.Event()
drive_set = False


def emulator(path, method='GET', timeout=5, attempts=3):
    for attempt in range(attempts):
        try:
            with urllib.request.urlopen(urllib.request.Request(BASE + path, method=method), timeout=timeout) as response:
                return json.load(response)
        except (OSError, http.client.HTTPException) as e:
            if getattr(e, 'code', 500) < 500 or attempt == attempts - 1:
                raise
            time.sleep(0.2)


def heartbeat():
    while not stop.is_set():
        try:
            # 긴 controls 요청과 별도로 3초 활성 제한 안에 heartbeat를 유지한다.
            emulator('/browser/session?client=hyundai-sun-drive', 'POST', timeout=1, attempts=1)
        except Exception:
            pass
        stop.wait(0.5)


HTML = '''<!doctype html><html lang="ko"><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1"><title>여의도 주행 속도</title>
<style>body{background:#f4f6f8;color:#182631;font:18px system-ui;max-width:640px;margin:60px auto;padding:24px}
article{background:white;border-radius:24px;padding:32px}h1{font-size:30px}p{line-height:1.7;color:#52606c}
button,input{font:inherit;border-radius:12px;padding:14px;border:1px solid #ccd5dd;margin:5px}button{cursor:pointer;background:#e8f5ef}
input{width:100px}#status{font-size:23px;color:#176851}small{color:#667580}</style><article>
<h1>여의도 주행 속도</h1><p>기존 앱 화면에서 <b>주행 시작</b>을 누른 다음 속도를 바꿔보세요.<br>
0 km/h면 정차하고, 속도를 올리면 지도 위 차량이 빨라집니다.</p>
<div><button onclick="setSpeed(0)">정차 · 0</button><button onclick="setSpeed(20)">20 km/h</button>
<button onclick="setSpeed(40)">40 km/h</button><button onclick="setSpeed(60)">60 km/h</button></div>
<p><input id="speed" type="number" min="0" max="100" value="40"> km/h <button onclick="setSpeed(Number(document.querySelector('#speed').value))">속도 적용</button></p>
<p id="status">연결 확인 중…</p><small>실제 에뮬레이터 차량 속도 입력 → AAOS 차량 API → 앱.<br>
좌석 탑승 정보는 Pleos SDK 사용. 지도 위치는 속도를 적분한 경로 시뮬레이션이며 실제 GPS가 아닙니다.<br>
이 제어 도구가 실행 중이면 에뮬레이터 활성 상태가 유지됩니다. 종료 전 정차를 눌러주세요.</small></article>
<script>
async function setSpeed(speed){try{let r=await fetch('/speed?value='+encodeURIComponent(speed),{method:'POST'});let s=await r.json();if(!r.ok)throw Error(s.error);await update()}catch(e){document.querySelector('#status').textContent=e.message}}
async function update(){try{let r=await fetch('/state');let s=await r.json();if(!r.ok)throw Error(s.error);document.querySelector('#status').textContent=`${s.active?'연결됨':'활성화 대기'} · ${s.speed} km/h · 기어 ${s.gear}` }catch(e){document.querySelector('#status').textContent='연결 확인: '+e.message}}
setInterval(update,1000);update();
</script></html>'''


class Handler(BaseHTTPRequestHandler):
    def send_json(self, data, status=200):
        self.send_response(status)
        self.send_header('Content-Type', 'application/json; charset=utf-8')
        self.end_headers()
        self.wfile.write(json.dumps(data, ensure_ascii=False).encode())

    def do_GET(self):
        try:
            if self.path == '/':
                self.send_response(200)
                self.send_header('Content-Type', 'text/html; charset=utf-8')
                self.end_headers()
                self.wfile.write(HTML.encode())
            elif self.path == '/state':
                s = emulator('/vehicle/state')
                self.send_json(dict(active=s['browser']['active'], speed=s['controls']['speed_kph'], gear=s['gear']['actual']['value']))
            else:
                self.send_error(404)
        except Exception as e:
            self.send_json({'error': str(e)}, 502)

    def do_POST(self):
        global drive_set
        # A browser on another origin cannot silently change the simulator.
        if self.headers.get('Origin') not in (None, 'http://127.0.0.1:8766', 'http://localhost:8766'):
            self.send_error(403)
            return
        parts = urllib.parse.urlparse(self.path)
        if parts.path != '/speed':
            self.send_error(404)
            return
        try:
            speed = float(urllib.parse.parse_qs(parts.query)['value'][0])
            if not 0 <= speed <= 100:
                raise ValueError('속도는 0~100 km/h로 입력하세요.')
            speed = round(speed)  # 에뮬레이터 controls endpoint는 정수 km/h를 받는다.
            if not drive_set:
                emulator('/vehicle/gear?gear=Drive', 'PUT')
                drive_set = True
            emulator('/vehicle/controls?' + urllib.parse.urlencode(dict(speed=speed, accelerator=0, brake=0)), 'PUT')
            self.send_json({'requested_kph': speed})
        except (ValueError, KeyError) as e:
            self.send_json({'error': str(e)}, 400)
        except Exception as e:
            self.send_json({'error': str(e)}, 502)

    def log_message(self, *args):
        pass


if __name__ == '__main__':
    threading.Thread(target=heartbeat, daemon=True).start()
    try:
        emulator('/vehicle/hvac/mode?mode=subscribe_hvac_base', 'PUT')
    except Exception as e:
        print('AVD initialization:', str(e), flush=True)
    print('Open http://127.0.0.1:8766/ | Ctrl+C to stop', flush=True)
    try:
        ThreadingHTTPServer(('127.0.0.1', 8766), Handler).serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        stop.set()
        try:
            emulator('/vehicle/controls?speed=0&accelerator=0&brake=0', 'PUT')
            emulator('/browser/session?client=hyundai-sun-drive&closing=1', 'POST')
        except Exception:
            pass
