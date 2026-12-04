// Isolated fixture: never contacts the user's phone or library.
const {chromium}=require(process.env.PLAYWRIGHT_MODULE||'playwright');
const assert=require('node:assert/strict'),path=require('node:path'),fs=require('node:fs/promises');
const {wave}=require('./together-fixture.cjs');
(async()=>{
 const browser=await chromium.launch({headless:true,...(process.env.CHROMIUM_PATH?{executablePath:process.env.CHROMIUM_PATH}:{})});
 try{
  const page=await browser.newPage(),errors=[],likes=[],syncs=[];page.on('pageerror',e=>{errors.push(e.message);console.error(e.message);});
  const track={id:'song',title:'Ночная волна',artist:'Исполнитель',duration:180000,favorite:0};let failure,backgroundRevision=0;
  let backgroundStatus={state:'error',code:'connection'};
  const discovered='http://discovered.test:8865';
  await page.addInitScript(()=>{
   localStorage.setItem('pain_performance_mode','full');
   localStorage.setItem('pain_phone_url','http://last-session.test:8865');
  });
  let release,arrived;const received=new Promise(r=>arrived=r);
  await page.route('**/*',async route=>{
   const request=route.request(),url=new URL(request.url());
   const json=value=>route.fulfill({contentType:'application/json',body:JSON.stringify(value)});
   if(url.pathname==='/api/sync-phone'){
    syncs.push(request.postDataJSON());
    if(failure)return route.fulfill({status:500,json:{code:failure}});
    if(syncs.length===1){arrived();await new Promise(r=>release=r);}
    return json({phoneUrl:'http://phone.test:8865',library:{tracks:[{...track,favorite:syncs.length===1?0:1}]},stats:{plays:[],slices:[]}});
   }
   if(url.pathname==='/api/sync-like'){likes.push(request.postDataJSON());return json({status:'ok',syncedToPhone:true});}
   if(url.pathname==='/api/sync-status')return json({...backgroundStatus,revision:backgroundRevision});
   if(url.pathname==='/api/devices'&&backgroundRevision)return json([{url:discovered,ip:'discovered.test',port:8865,name:'Phone',tracks:1}]);
   if(url.pathname==='/api/cached-track/song')return backgroundRevision && !url.searchParams.has('phoneUrl')
    ?route.fulfill({contentType:'audio/wav',body:wave(3)}):route.fulfill({status:502,body:'Phone unavailable'});
   if(url.pathname==='/api/audio-status/song')return json({local:false,issue:{code:'PHONE_UNAVAILABLE'}});
   if(url.pathname.startsWith('/api/'))return json(url.pathname==='/api/saved-library'?{tracks:[track]}:url.pathname==='/api/saved-stats'?{plays:[],slices:[]}:url.pathname==='/api/cached-tracks'?{cached:[]}:[]);
   if(url.origin!=='http://pain.test')return route.abort();
   const file=url.pathname.startsWith('/assets/')?path.join(__dirname,'..',url.pathname):path.join(__dirname,'../src',url.pathname==='/'?'index.html':url.pathname);
   try{return await route.fulfill({contentType:({'.html':'text/html','.js':'application/javascript','.css':'text/css','.ttf':'font/ttf'})[path.extname(file)]||'application/octet-stream',body:await fs.readFile(file)});}catch(_){return route.fulfill({status:404,body:''});}
  });
  await page.goto('http://pain.test/#library');
  await page.waitForFunction(()=>document.querySelector('#sidebarStatusText').textContent==='No phone detected');
  assert.equal(await page.locator('.toast[role="status"]').count(),0,'offline startup is quiet with a previously paired phone');
  await page.locator('.track-row-title').click();
  await page.waitForFunction(()=>[...document.querySelectorAll('.toast')].some(el=>el.textContent.includes('no copy on this PC')));
  backgroundStatus={state:'ok'};
  await page.locator('.nav-item[data-view="library"]').click();
  const favorite=page.locator(':is(.row-fav-btn,.card-fav-btn):visible').first();await favorite.waitFor();
  await page.locator('#phoneIpInput').evaluate(input=>input.value='http://phone.test:8865/');
  await page.locator('#syncAllBtn').evaluate(button=>button.click());await received;
  await page.locator('#syncAllBtn').evaluate(button=>button.click());
  const likeResponse=page.waitForResponse(r=>r.url().endsWith('/api/sync-like'));await favorite.click();await likeResponse;
  const response=page.waitForResponse(r=>r.url().endsWith('/api/sync-phone'));release();await response;
  await page.waitForFunction(()=>!document.getElementById('progressBanner')?.classList.contains('active'));
  assert.equal(syncs.length,1,'overlapping exchanges');assert.equal(syncs[0].phoneUrl,'http://phone.test:8865');
  assert.equal(likes.length,1,'duplicate relay');assert.equal(likes[0].favorite,1);
  assert.equal(await favorite.evaluate(b=>b.classList.contains('active')),true,'stale snapshot cannot undo a like');
  const next=page.waitForResponse(r=>r.url().endsWith('/api/sync-phone'));await page.locator('#syncAllBtn').evaluate(button=>button.click());await next;
  assert.equal(await favorite.evaluate(b=>b.classList.contains('active')),true);
  track.title='Новое название с телефона';
  await page.locator('#syncAllBtn').evaluate(button=>button.click());
  await page.waitForFunction(()=>document.querySelector('.track-row-title')?.textContent==='Новое название с телефона');
  failure='connection';await page.locator('#syncAllBtn').evaluate(button=>button.click());
  await page.waitForFunction(()=>document.querySelector('.toast[role="status"]')?.textContent.includes('Phone unavailable'));
  failure='update';await page.locator('#syncAllBtn').evaluate(button=>button.click());
  await page.waitForFunction(()=>document.querySelector('.toast[role="status"]')?.textContent.includes('Update PAIN'));
  assert.equal(await page.evaluate(()=>PainPlayer.getTracks().length),1,'sync failure keeps the library');
  failure=false;await page.locator('#syncAllBtn').evaluate(button=>button.click());
  await page.waitForFunction(()=>!document.querySelector('.toast[role="status"]'));
  const previousRequests=syncs.length;
  await page.locator('#phoneIpInput').evaluate(input=>input.value='http://typing.test:8865');
  track.title='Фоновый снимок';backgroundRevision=1;
  await page.waitForFunction(()=>document.querySelector('.track-row-title')?.textContent==='Фоновый снимок');
  assert.equal(syncs.length,previousRequests,'the renderer reads the local snapshot without requesting another phone exchange');
  assert.equal(await page.locator('#phoneIpInput').inputValue(),'http://typing.test:8865','discovery must not overwrite an address being edited');
  const audioRequest=page.waitForRequest(r=>new URL(r.url()).pathname==='/api/cached-track/song');
  await page.locator('.track-row-title').click();
  assert.equal(new URL((await audioRequest).url()).searchParams.get('fallbackPhoneUrl'),discovered,'the device selected by discovery is also saved for fallback');
  await page.waitForFunction(()=>PainPlayer.getAudio().currentTime>.05);
  assert.deepEqual(errors,[]);console.log('PASS: quiet offline startup, missing local copy explained, manual sync errors, concurrent like, new phone playback with an address draft');
 }finally{await browser.close();}
})().catch(e=>{console.error(e);process.exit(1);});
