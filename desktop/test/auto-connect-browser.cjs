const test = require('node:test');
const assert = require('node:assert/strict');
const dgram = require('node:dgram');
const http = require('node:http');
const fs = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');
const {spawn} = require('node:child_process');
const {once} = require('node:events');
const {setTimeout: delay} = require('node:timers/promises');
const {chromium} = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const {wave} = require('./together-fixture.cjs');

async function phoneAt(t, host, port, id, discoveryPort) {
  const audio = wave(8);
  const track = {id, title:id, artist:'Test artist', duration:8000, bytes:audio.length, mime:'audio/wav'};
  const requests = [];
  const phone = http.createServer((req, res) => {
    requests.push(req.url);
    if (req.url === '/api/track/'+id) {
      res.writeHead(200, {'Content-Type':'audio/wav', 'Content-Length':audio.length});
      return res.end(audio);
    }
    const data = {
      '/api/status':{appName:'PAIN', status:'ok', tracks:1},
      '/api/library':{tracks:[track]},
      '/api/stats':req.method==='POST' ? {status:'ok'} : {plays:[], slices:[]}
    };
    if (!data[req.url]) res.statusCode = 404;
    res.end(JSON.stringify(data[req.url] || {}));
  });
  phone.listen(port, host);
  await once(phone,'listening');
  const close = async () => {
    if (!phone.listening) return;
    const closed = once(phone,'close');
    phone.close();
    phone.closeAllConnections();
    await closed;
  };
  t.after(close);
  const httpPort = phone.address().port;
  const udp = dgram.createSocket('udp4');
  udp.bind(0, host);
  await once(udp,'listening');
  try {
    const announcement = Buffer.from('PAIN_DEVICE|Android|'+httpPort+'|1');
    await new Promise((resolve,reject) => udp.send(announcement, discoveryPort, '127.0.0.1', error => error ? reject(error) : resolve()));
  } finally { udp.close(); }
  return {close, port:httpPort, url:'http://'+host+':'+httpPort, requests};
}

test('UDP discovery syncs and plays on first launch and after a phone changes IP without touching Devices', {timeout:30000}, async t => {
  const dir = await fs.mkdtemp(path.join(os.tmpdir(),'pain-auto-connect-'));
  const data = path.join(dir,'data');
  await fs.mkdir(data);
  await fs.writeFile(path.join(data,'performance-mode.json'),'{"mode":"maximum"}');
  await fs.writeFile(path.join(data,'network-preferences.json'),'{"autoUpdates":false}');
  for (const name of ['genre-preferences','lyrics-preferences','discord-presence']) {
    await fs.writeFile(path.join(data,name+'.json'),'{"enabled":false}');
  }
  // Keep the actual discovery socket and protocol, confining all UDP traffic to loopback.
  const bootstrap = `
    const dgram=require('node:dgram'), create=dgram.createSocket;
    let udp;
    dgram.createSocket=(...args)=>{
      udp=create(...args);
      const bind=udp.bind.bind(udp);
      udp.bind=(_port,ready)=>bind(0,'127.0.0.1',ready);
      return udp;
    };
    const server=require('./src/server');
    server.once('listening',()=>udp.once('listening',()=>process.send({http:server.address().port,udp:udp.address().port})));
  `;
  const child = spawn(process.execPath,['-e',bootstrap],{
    cwd:path.join(__dirname,'..'), stdio:['ignore','ignore','pipe','ipc'],
    env:{...process.env,PAIN_DATA_DIR:dir,PAIN_DISCOVERY:'true',PAIN_PULSEFLOW_AUTO_INDEX:'false',OPEN_BROWSER:'false'}
  });
  let browser;
  t.after(async () => {
    try { await browser?.close(); }
    finally {
      if (child.exitCode===null && child.signalCode===null) {
        const closed=once(child,'exit'); child.kill(); await closed;
      }
      await fs.rm(dir,{recursive:true,force:true});
    }
  });
  const [ports] = await once(child,'message',{signal:AbortSignal.timeout(6000)});
  const base='http://127.0.0.1:'+ports.http;
  async function awaitTrack(id) {
    for (let i=0;i<60;i++) {
      const library=await fetch(base+'/api/saved-library').then(r=>r.json());
      if (library.tracks.some(track=>track.id===id)) return;
      await delay(100);
    }
    assert.fail('Automatic sync did not receive '+id);
  }

  browser=await chromium.launch({headless:true,...(process.env.CHROMIUM_PATH?{executablePath:process.env.CHROMIUM_PATH}:{})});
  const page=await browser.newPage();
  page.setDefaultTimeout(5000);
  const manualRequests=[];
  page.on('request',req=>{
    if(['/api/phone-status','/api/sync-phone'].includes(new URL(req.url()).pathname)) manualRequests.push(req.url());
  });
  await page.addInitScript(()=>localStorage.setItem('pain_performance_mode','maximum'));
  await page.goto(base+'/#library');
  await page.waitForFunction(()=>document.querySelector('#sidebarStatusText').textContent==='No phone detected');
  const first=await phoneAt(t,'127.0.0.1',0,'first',ports.udp);
  await awaitTrack('first');
  await page.locator('tr[data-track-id="first"] .col-title').click();
  await page.waitForFunction(()=>PainPlayer.getAudio().currentTime>.05);

  // Reopen while still connected, then move the phone between normal UI polls.
  await page.reload();
  await page.waitForFunction(url=>localStorage.getItem('pain_phone_url')===url,first.url);
  assert.match(await page.locator('#deviceInfoText').textContent(),/Connected.*PAIN/);
  await first.close();
  const moved=await phoneAt(t,'127.0.0.2',first.port,'after-move',ports.udp);
  await awaitTrack('after-move');
  assert.equal(await page.evaluate(()=>localStorage.getItem('pain_phone_url')),first.url,'the window has not polled the new address yet');
  await page.locator('tr[data-track-id="after-move"] .col-title').click();
  await page.waitForFunction(()=>PainPlayer.getTrack()?.id==='after-move' && !PainPlayer.getAudio().paused && PainPlayer.getAudio().currentTime>.05);
  assert.ok(moved.requests.includes('/api/track/after-move'));
  assert.equal(await fs.readFile(path.join(data,'last_phone_ip.txt'),'utf8'),new URL(moved.url).host);
  const other=await phoneAt(t,'127.0.0.3',first.port,'other-phone',ports.udp);
  await page.waitForFunction(async url=>{
    const devices=await fetch('/api/devices').then(response=>response.json());
    return devices.some(device=>device.url===url);
  },other.url);
  const devices=await fetch(base+'/api/devices').then(r=>r.json());
  assert.equal(devices[0].url,moved.url,'a second reachable phone must not displace the connected one');
  // Even a conflicting window hint must not redirect an uncached request.
  const result=await fetch(base+'/api/cached-track/after-move?refresh=1&fallbackPhoneUrl='+encodeURIComponent(other.url));
  assert.equal(result.status,200);
  await result.arrayBuffer();
  assert.ok(!other.requests.includes('/api/track/after-move'));
  assert.deepEqual(manualRequests,[]);
});
