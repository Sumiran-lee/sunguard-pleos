// Local WebGL regression capture using a private headless Chrome profile.
import { spawn } from 'node:child_process';
import { writeFile, mkdir, mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { resolve, join } from 'node:path';
const profile = await mkdtemp(join(tmpdir(), 'sunguard-review-'));
const chrome = spawn('/Applications/Google Chrome.app/Contents/MacOS/Google Chrome', ['--headless=new', `--user-data-dir=${profile}`, '--remote-debugging-port=9225', '--hide-scrollbars', '--no-first-run', 'about:blank'], { stdio: 'ignore' });
const pause = ms => new Promise(r => setTimeout(r, ms));
let ws;
try {
  let tabs;
  for (let i = 0; i < 150; i++) {
    try { tabs = await fetch('http://127.0.0.1:9225/json').then(r => r.json()); if (tabs.length) break; } catch {}
    await pause(200);
  }
  ws = new WebSocket(tabs.find(t => t.type === 'page').webSocketDebuggerUrl);
  await new Promise((ok, fail) => { ws.onopen = ok; ws.onerror = fail; });
  let next = 0; const waiting = new Map();
  ws.onmessage = e => { const m = JSON.parse(e.data); if (m.id) { const p = waiting.get(m.id); waiting.delete(m.id); m.error ? p.reject(new Error(JSON.stringify(m.error))) : p.resolve(m.result); } };
  const call = (method, params = {}) => new Promise((resolve, reject) => { const id = ++next; waiting.set(id, { resolve, reject }); ws.send(JSON.stringify({ id, method, params })); });
  const js = async expression => { const r = await call('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true }); if (r.exceptionDetails) throw new Error(JSON.stringify(r.exceptionDetails)); return r.result.value; };
  await call('Page.enable');
  const out = resolve(process.env.REVIEW_OUT || '../../design-previews/grandeur-upgrade/final');
  await mkdir(out, { recursive: true });
  const jobs = process.argv.slice(2).length ? process.argv.slice(2).map(s => { const i=s.indexOf('='); return [s.slice(0,i),s.slice(i+1)]; }) : [
    ['exterior', 'render.html?scene=exterior&w=1200&h=720'],
    ['rear', 'render.html?scene=exterior&w=1200&h=720&orbit=110'],
    ['cabin', 'render.html?scene=cabin&w=1200&h=720'],
    ['driver', 'app.html?screen=visual&vcam=DRIVER&w=1280&h=800'],
    ['main', 'app.html?screen=main&cam=EXTERIOR&w=1280&h=800'],
    ['main-cabin', 'app.html?screen=main&cam=CABIN&w=1280&h=800'],
    ['main-top', 'app.html?screen=main&cam=TOP&w=1280&h=800'],
    ['drive', 'app.html?screen=drive&w=1280&h=800'],
  ];
  const reports = [];
  for (const [name, path] of jobs) {
    const query = new URL(path, 'http://127.0.0.1:8765');
    const width = +(query.searchParams.get('w') || 1200), height = +(query.searchParams.get('h') || 720);
    await call('Emulation.setDeviceMetricsOverride', { width, height, deviceScaleFactor: 1, mobile: false });
    await call('Page.navigate', { url: query.href });
    let ready = false;
    for (let i = 0; i < 200; i++) {
      try { ready = await js('document.title === "done"'); } catch {}
      if (ready) break;
      await pause(100);
    }
    if (!ready) throw new Error(`Preview did not finish: ${path}`);
    await js('document.fonts.ready');
    let interaction = null;
    if (process.env.REVIEW_TOUCH === '1' && name === 'interactive') {
      await call('Page.captureScreenshot', { format: 'png' });
      await call('Emulation.setTouchEmulationEnabled', {enabled:true,maxTouchPoints:2});
      const pose = () => js(`(()=>{const v=document.querySelector('canvas').grandeurView;return {yaw:v.opts.orbit||0,pitch:v.opts.pitch||0,zoom:v.opts.zoom||1};})()`);
      const before=await pose();
      await call('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{x:width*.4,y:height*.5}]});
      await call('Input.dispatchTouchEvent',{type:'touchMove',touchPoints:[{x:width*.4+100,y:height*.5+60}]});
      await call('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]});
      await pause(100); const dragged=await pose();
      await call('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{x:width*.35,y:height*.45,id:1},{x:width*.5,y:height*.45,id:2}]});
      await call('Input.dispatchTouchEvent',{type:'touchMove',touchPoints:[{x:width*.35-35,y:height*.45,id:1},{x:width*.5+35,y:height*.45,id:2}]});
      await call('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]});
      await pause(100); const pinched=await pose();
      await js(`[...document.querySelectorAll('div.pillbtn')].find(e=>e.textContent==='시점 초기화').click()`);
      const reset=await pose();
      const controls=await js(`(()=>{const v=document.querySelector('canvas').grandeurView,s=Grandeur.data.scenes[v.opts.scene],old=s.globals.uRoofL[0];document.querySelector('.roof-controls button').click();document.querySelector('.blind-controls button').click();return {roofChanged:s.globals.uRoofL[0]!==old,blindClosed:s.globals.uCurtain[0]===1,blindVisible:s.parts.some(p=>Grandeur.data.index.parts[p.i].name==='curtain:REAR_LEFT_DOOR'&&p.visible)};})()`);
      interaction={before,dragged,pinched,reset,...controls};
      if(dragged.yaw===before.yaw||dragged.pitch===before.pitch||pinched.zoom<=dragged.zoom||reset.yaw!==0||reset.pitch!==0||reset.zoom!==1||!controls.roofChanged||!controls.blindClosed||!controls.blindVisible)throw new Error('Interaction failed: '+JSON.stringify(interaction));
    }
    const shot = await call('Page.captureScreenshot', { format: 'png' });
    const report = await js(`({rig:Grandeur.check(), errors:[...document.querySelectorAll('canvas')].map(c=>c.getContext('webgl')?.getError() || 0), log:document.querySelector('#log')?.textContent || '', vertices:Grandeur.data.index.parts.reduce((n,p)=>n+p.count,0)})`);
    if (report.rig.length || report.errors.some(e => e)) throw new Error(JSON.stringify(report));
    if (!report.errors.length) throw new Error('No rendered canvas: ' + path);
    await writeFile(join(out, name + '.png'), Buffer.from(shot.data, 'base64'));
    reports.push({ name, ...report, ...(interaction ? {interaction} : {}) }); console.log(JSON.stringify(reports.at(-1)));
  }
  await writeFile(join(out, 'web-validation.json'), JSON.stringify(reports, null, 2));
} finally {
  ws?.close(); chrome.kill();
  await pause(500); await rm(profile, { recursive: true, force: true, maxRetries: 3 });
}
