"""차량 리모컨: 페달로 속도, 좌석 탑승, 안전벨트를 한 화면에서 조작한다.

Pleos 에뮬레이터 콘솔(8088)에 값을 넣는다. 앱 상태를 직접 바꾸지 않는다.
실행:  python tools/car_remote.py   →  http://127.0.0.1:8770/
필요:  adb -s emulator-5554 forward tcp:8088 tcp:8088   (connect-tablet.ps1이 해 준다)
"""
import json
import http.client
import os
import subprocess
import threading
import time
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

BASE = 'http://127.0.0.1:8088'
PORT = 8770
EMULATOR = os.environ.get('EMULATOR_SERIAL', 'emulator-5554')
ADB = os.path.join(os.environ.get('LOCALAPPDATA', ''), 'Android', 'Sdk', 'platform-tools', 'adb.exe')
if not os.path.exists(ADB):
    ADB = 'adb'

SEATS = ['driver', 'passenger', 'rear_left', 'rear_right']
# AAOS VehicleAreaSeat (한국 차: 운전석 = 1열 왼쪽)
SEAT_AREA = {'driver': 0x0001, 'passenger': 0x0004, 'rear_left': 0x0010, 'rear_right': 0x0040}
SEAT_BELT_BUCKLED = 0x15200B82

stop = threading.Event()
lock = threading.Lock()
target_kph = 0
gear = 'Park'
belted = {s: False for s in SEATS}
belt_method = None  # 'console' | 'vhal' | None(아직 모름)
last_error = ''


def emulator(path, method='GET', timeout=4):
    with urllib.request.urlopen(urllib.request.Request(BASE + path, method=method), timeout=timeout) as r:
        body = r.read()
        return json.loads(body) if body else {}


def keep_alive():
    """콘솔은 3초 하트비트가 없으면 비활성, 속도는 2초마다 다시 보내야 유지된다."""
    global last_error
    while not stop.is_set():
        try:
            emulator('/browser/session?client=hyundai-sun-remote', 'POST', timeout=1)
            with lock:
                kph = target_kph
            emulator('/vehicle/controls?' + urllib.parse.urlencode(dict(speed=round(kph), accelerator=0, brake=0)), 'PUT', timeout=2)
            last_error = ''
        except Exception as e:
            last_error = str(e)
        stop.wait(0.7)


def set_gear(value):
    global gear
    emulator('/vehicle/gear?gear=' + value, 'PUT')
    gear = value


def set_speed(kph):
    global target_kph
    kph = max(0.0, min(160.0, kph))
    with lock:
        target_kph = kph
    if kph > 0 and gear != 'Drive':
        set_gear('Drive')
    emulator('/vehicle/controls?' + urllib.parse.urlencode(dict(speed=round(kph), accelerator=0, brake=0)), 'PUT', timeout=2)


def set_occupied(seat, value):
    emulator('/vehicle/seat?' + urllib.parse.urlencode(dict(kind='occupied', area=seat, value=str(value).lower())), 'PUT')


def set_belt(seat, value):
    """콘솔에 벨트 입력이 있으면 그것을, 없으면 adb로 VHAL 값을 넣는다."""
    global belt_method
    if belt_method in (None, 'console'):
        try:
            emulator('/vehicle/seat?' + urllib.parse.urlencode(dict(kind='belted', area=seat, value=str(value).lower())), 'PUT')
            belt_method = 'console'
            belted[seat] = value
            return
        except Exception:
            if belt_method == 'console':
                raise
    out = subprocess.run([ADB, '-s', EMULATOR, 'shell', 'cmd', 'car_service', 'inject-vhal-event',
                          hex(SEAT_BELT_BUCKLED), str(SEAT_AREA[seat]), '1' if value else '0'],
                         capture_output=True, text=True, timeout=10)
    msg = (out.stdout + out.stderr).strip()
    if out.returncode != 0 or 'rror' in msg or 'xception' in msg:
        raise RuntimeError('벨트 입력 실패: ' + (msg or f'adb exit {out.returncode}'))
    belt_method = 'vhal'
    belted[seat] = value


def state():
    s = emulator('/vehicle/state', timeout=2)
    occ = (s.get('seat') or {}).get('occupied') or {}
    return dict(
        active=s.get('browser', {}).get('active'),
        speed=s.get('controls', {}).get('speed_kph'),
        target=round(target_kph),
        gear=(s.get('gear') or {}).get('actual', {}).get('value', gear),
        occupied={k: bool(occ.get(k)) for k in SEATS},
        belted=belted,
        beltMethod=belt_method,
        error=last_error,
    )


HTML = r'''<!doctype html><html lang="ko"><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,user-scalable=no"><title>차량 리모컨</title>
<style>
*{box-sizing:border-box;-webkit-user-select:none;user-select:none;-webkit-tap-highlight-color:transparent}
body{margin:0;background:#eef1f4;color:#18222c;font:16px/1.4 system-ui,"Malgun Gothic",sans-serif}
main{max-width:980px;margin:0 auto;padding:20px;display:grid;grid-template-columns:1fr 1fr;gap:16px}
section{background:#fff;border-radius:22px;padding:22px}
h2{margin:0 0 14px;font-size:17px;color:#5b6773;font-weight:600}
#status{grid-column:1/-1;display:flex;gap:14px;align-items:center;padding:14px 22px}
.dot{width:10px;height:10px;border-radius:50%;background:#c4ccd4}.ok{background:#22a06b}.bad{background:#e5484d}
#speed{font-size:84px;font-weight:700;letter-spacing:-2px;line-height:1;font-variant-numeric:tabular-nums}
#speed small{font-size:22px;color:#7a8692;font-weight:500;margin-left:6px}
#target{color:#7a8692;margin-top:4px}
.pedals{display:flex;gap:14px;margin-top:20px;align-items:flex-end}
.pedal{flex:1;border:0;border-radius:18px;color:#fff;font-size:20px;font-weight:700;touch-action:none;cursor:pointer;transition:transform .05s}
.pedal:active,.pedal.on{transform:scale(.96)}
#brake{height:120px;background:#d6455d}#gas{height:170px;background:#1f9d6b}
.row{display:flex;gap:8px;flex-wrap:wrap;margin-top:14px}
.btn{border:1px solid #d3dae1;background:#f6f8fa;border-radius:12px;padding:12px 16px;font:inherit;cursor:pointer}
.btn.sel{background:#18222c;color:#fff;border-color:#18222c}
.car{display:grid;grid-template-columns:1fr 1fr;gap:12px;margin-top:6px}
.seat{border:2px solid #d3dae1;border-radius:18px;padding:14px;text-align:center;background:#f8fafb}
.seat.occ{border-color:#18222c;background:#fff}
.seat b{display:block;margin-bottom:10px}
.seat button{width:100%;margin-top:6px;border:0;border-radius:10px;padding:12px;font:inherit;cursor:pointer;background:#e7ebef;color:#55616d}
.seat button.on{background:#18222c;color:#fff}.seat button.belt.on{background:#1f7ae0}
.seat button:disabled{opacity:.35}
.front{grid-column:1/-1;text-align:center;color:#9aa4ae;font-size:13px;letter-spacing:4px}
#msg{color:#e5484d;min-height:1.4em;grid-column:1/-1;padding:0 6px}
kbd{background:#eef1f4;border-radius:6px;padding:1px 6px;font-size:13px}
@media(max-width:760px){main{grid-template-columns:1fr}}
</style>
<main>
<section id="status"><span class="dot" id="dot"></span><span id="conn">연결 확인 중…</span><span style="flex:1"></span>
<button class="btn" data-gear="Park">P</button><button class="btn" data-gear="Drive">D</button></section>
<section>
<h2>속도</h2>
<div id="speed">0<small>km/h</small></div><div id="target">목표 0 km/h</div>
<div class="pedals"><button class="pedal" id="brake">브레이크</button><button class="pedal" id="gas">가속</button></div>
<div class="row">
<button class="btn" data-kph="0">정차</button><button class="btn" data-kph="30">30</button><button class="btn" data-kph="50">50</button>
<button class="btn" data-kph="80">80</button><button class="btn" data-kph="100">100</button><button class="btn" data-kph="110">110</button></div>
<p style="color:#7a8692;font-size:14px;margin:14px 0 0">페달을 누르고 있으면 속도가 오르내리고, 떼면 그 속도로 계속 달려요.
키보드: <kbd>↑</kbd> 가속 <kbd>↓</kbd> 브레이크 <kbd>Space</kbd> 정차</p>
</section>
<section>
<h2>좌석 · 안전벨트</h2>
<div class="car" id="car"><div class="front">▲ 앞</div></div>
<p id="beltNote" style="color:#7a8692;font-size:14px;margin:14px 0 0"></p>
</section>
<div id="msg"></div>
</main>
<script>
const NAMES={driver:'운전석',passenger:'동승석',rear_left:'뒷좌석 왼쪽',rear_right:'뒷좌석 오른쪽'};
const $=s=>document.querySelector(s);
let st=null,target=0,gas=false,brake=false,lastSent=-1,sending=false;
async function post(path){const r=await fetch(path,{method:'POST'});const j=await r.json().catch(()=>({}));if(!r.ok)throw Error(j.error||r.status);return j}
function msg(t){$('#msg').textContent=t||''}
// 운전석은 왼쪽 앞, 동승석은 오른쪽 앞
for(const k of ['driver','passenger','rear_left','rear_right']){
  const d=document.createElement('div');d.className='seat';d.id='seat-'+k;
  d.innerHTML=`<b>${NAMES[k]}</b><button class="occ">탑승</button><button class="belt">벨트</button>`;
  d.querySelector('.occ').onclick=()=>act(`/seat?seat=${k}&value=${!(st&&st.occupied[k])}`);
  d.querySelector('.belt').disabled=true;
  $('#car').appendChild(d)}
async function act(p){try{msg('');await post(p);await refresh()}catch(e){msg(e.message)}}
document.querySelectorAll('[data-kph]').forEach(b=>b.onclick=()=>{target=+b.dataset.kph;send(true)});
document.querySelectorAll('[data-gear]').forEach(b=>b.onclick=()=>act('/gear?value='+b.dataset.gear));
function hold(el,on){const set=v=>{on(v);el.classList.toggle('on',v)};
  el.addEventListener('pointerdown',e=>{el.setPointerCapture(e.pointerId);set(true)});
  for(const ev of ['pointerup','pointercancel','lostpointercapture'])el.addEventListener(ev,()=>set(false))}
hold($('#gas'),v=>gas=v);hold($('#brake'),v=>brake=v);
addEventListener('keydown',e=>{if(e.key==='ArrowUp')gas=true;if(e.key==='ArrowDown')brake=true;if(e.key===' '){target=0;send(true)}if(e.key.startsWith('Arrow')||e.key===' ')e.preventDefault()});
addEventListener('keyup',e=>{if(e.key==='ArrowUp')gas=false;if(e.key==='ArrowDown')brake=false});
// 페달: 가속 초당 +12 km/h, 브레이크 초당 -30 km/h
let prev=performance.now();
function tick(now){const dt=(now-prev)/1000;prev=now;
  if(gas)target=Math.min(160,target+12*dt);if(brake)target=Math.max(0,target-30*dt);
  $('#target').textContent='목표 '+Math.round(target)+' km/h';send(false);requestAnimationFrame(tick)}
requestAnimationFrame(tick);
async function send(force){const v=Math.round(target);if(sending||(!force&&v===lastSent))return;sending=true;
  try{await post('/speed?value='+v);lastSent=v}catch(e){msg(e.message)}finally{sending=false}}
async function refresh(){try{const r=await fetch('/state');st=await r.json();if(!r.ok)throw Error(st.error);
  $('#dot').className='dot '+(st.active&&!st.error?'ok':'bad');
  $('#conn').textContent=st.error?'콘솔 오류: '+st.error:(st.active?'에뮬레이터 연결됨':'활성화 대기');
  $('#speed').innerHTML=Math.round(st.speed||0)+'<small>km/h</small>';
  document.querySelectorAll('[data-gear]').forEach(b=>b.classList.toggle('sel',st.gear===b.dataset.gear));
  for(const k in NAMES){const d=$('#seat-'+k),o=st.occupied[k];d.classList.toggle('occ',o);
    const ob=d.querySelector('.occ');ob.classList.toggle('on',o);ob.textContent=o?'탑승 중':'비어 있음';
    d.querySelector('.belt').textContent='벨트 (에뮬레이터 미지원)'}
  $('#beltNote').textContent='안전벨트는 에뮬레이터 콘솔에 입력이 없고, adb 주입도 막혀 있어 바꿀 수 없어요.'
 }catch(e){$('#dot').className='dot bad';$('#conn').textContent='연결 안 됨: '+e.message+' (에뮬레이터 켜고 8088 포워드 확인)'}}
setInterval(refresh,1000);refresh();
</script></html>'''


class Handler(BaseHTTPRequestHandler):
    def send_json(self, data, status=200):
        body = json.dumps(data, ensure_ascii=False).encode()
        self.send_response(status)
        self.send_header('Content-Type', 'application/json; charset=utf-8')
        self.send_header('Content-Length', str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path == '/':
            body = HTML.encode()
            self.send_response(200)
            self.send_header('Content-Type', 'text/html; charset=utf-8')
            self.send_header('Content-Length', str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        elif self.path == '/state':
            try:
                self.send_json(state())
            except Exception as e:
                self.send_json({'error': str(e)}, 502)
        else:
            self.send_error(404)

    def do_POST(self):
        # 다른 사이트에서 몰래 차량 값을 바꾸지 못하게 한다.
        if self.headers.get('Origin') not in (None, f'http://127.0.0.1:{PORT}', f'http://localhost:{PORT}'):
            self.send_error(403)
            return
        u = urllib.parse.urlparse(self.path)
        q = {k: v[0] for k, v in urllib.parse.parse_qs(u.query).items()}
        try:
            if u.path == '/speed':
                set_speed(float(q['value']))
            elif u.path == '/gear':
                if q['value'] not in ('Park', 'Drive'):
                    raise ValueError('gear')
                if q['value'] == 'Park':
                    set_speed(0)
                set_gear(q['value'])
            elif u.path in ('/seat', '/belt'):
                seat = q['seat']
                if seat not in SEATS:
                    raise ValueError('seat')
                value = q['value'] == 'true'
                (set_occupied if u.path == '/seat' else set_belt)(seat, value)
            else:
                self.send_error(404)
                return
            self.send_json({'ok': True})
        except (ValueError, KeyError) as e:
            self.send_json({'error': f'잘못된 값: {e}'}, 400)
        except Exception as e:
            self.send_json({'error': str(e)}, 502)

    def log_message(self, *args):
        pass


if __name__ == '__main__':
    threading.Thread(target=keep_alive, daemon=True).start()
    print(f'차량 리모컨: http://127.0.0.1:{PORT}/   (Ctrl+C로 종료, 종료하면 정차)', flush=True)
    try:
        ThreadingHTTPServer(('127.0.0.1', PORT), Handler).serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        stop.set()
        try:
            emulator('/vehicle/controls?speed=0&accelerator=0&brake=0', 'PUT')
            emulator('/browser/session?client=hyundai-sun-remote&closing=1', 'POST')
        except Exception:
            pass
