import {before,after,afterEach,test} from 'node:test';
import assert from 'node:assert/strict';
import {createHash,randomBytes} from 'node:crypto';
import {spawn,execFileSync} from 'node:child_process';
import {open} from 'node:fs/promises';
import {mkdtempSync,rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {chromium} from 'playwright';

const base='http://localhost:8791', relay=process.env.TEST_LIVE_RELAY==='1', desktop=process.env.TEST_LIVE_DESKTOP==='1';
const wait=ms=>new Promise(r=>setTimeout(r,ms));
const wrangler='node_modules/wrangler/bin/wrangler.js';
let temp,app,turn,browser,pa,pb,pc,rid;
const errors=[];
const opt=(...args)=>['--var',...args];
const api=(page,url,data)=>page.evaluate(async({url,data})=>{const r=await fetch(url,data===undefined?{}:{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(data)});return {status:r.status,body:await r.json()}},{url,data});
const room=()=>`/api/r/${rid}`;
const close=async page=>{if(await page.locator('#liveDialog').isVisible())await page.locator('#liveCancel').click()};
const openTool=async(page,id)=>{await page.locator('#moreToggle').click();await page.locator(id).click();await page.locator('#livePeer option').first().waitFor({state:'attached'})};
const dialogStatus=(page,substring,timeout=30000)=>page.waitForFunction(s=>document.querySelector('#liveStatus').textContent.includes(s),substring,{timeout});
const openSession=async page=>{await page.locator('#liveStart').click();await pb.locator('#liveAccept').waitFor();await pb.locator('#liveAccept').click()};

before(async()=>{
 temp=mkdtempSync(join(tmpdir(),'blue-room-live-'));const secret=randomBytes(32).toString('hex');
 const cfg=['--var',`APP_SECRET:${secret}`,'--var','DEV_LOCAL:true'];
 const persist=join(temp,'state');execFileSync(process.execPath,[wrangler,'d1','migrations','apply','chat','--local','--persist-to',persist],{stdio:'pipe'});
 if(relay){const turnSecret=randomBytes(32).toString('hex');turn=spawn('turnserver',['-n','--no-cli','--no-tls','--no-dtls','--no-tcp-relay','--listening-ip=127.0.0.1','--relay-ip=127.0.0.1','--listening-port=3479','--min-port=55000','--max-port=55100','--realm=local.test','--use-auth-secret',`--static-auth-secret=${turnSecret}`,'--allow-loopback-peers','--no-multicast-peers','--relay-threads=1','--pidfile='+join(temp,'turn.pid'),'--log-file='+join(temp,'turn.log')],{stdio:'ignore'});
 for(const v of ['LIVE_RELAY_ENABLED:true','LIVE_TURN_URL:turn:127.0.0.1:3479?transport=udp',`LIVE_TURN_SECRET:${turnSecret}`])cfg.push(...opt(v));}
 app=spawn(process.execPath,[wrangler,'dev','--port','8791','--persist-to',persist,...cfg],{stdio:['ignore','pipe','pipe']});let logs='';app.stdout.on('data',d=>logs+=d);app.stderr.on('data',d=>logs+=d);
 let up=false;for(let i=0;i<60;i++){try{if((await fetch(base)).ok){up=true;break}}catch{}await wait(500)}assert.ok(up,logs);
 browser=await chromium.launch({headless:!desktop,args:['--no-sandbox','--no-proxy-server','--allow-loopback-in-peer-connection','--disable-gpu','--disable-features=WebRTCPipeWireCapturer','--auto-select-tab-capture-source-by-title=Live QA source']});
 [pa,pb,pc]=await Promise.all(Array.from({length:3},async()=>{
  const c=await browser.newContext();const p=await c.newPage();p.on('pageerror',e=>errors.push(e.message));
  await p.addInitScript(()=>{const Native=RTCPeerConnection;window.livePCs=[];window.RTCPeerConnection=class extends Native{constructor(v){super(v);window.livePCs.push(this)}}});return p;
 }));
 for(const [i,p] of [pa,pb,pc].entries()){await p.goto(base);await p.locator('#nickname').fill(`在线用户${i}`);await p.locator('#entryForm button').click();await p.waitForFunction(()=>document.getElementById('connection').textContent.includes('已建立'))}
 const created=await api(pa,'/api/rooms',{name:'实时协作测试',password:'test-password-live'});assert.equal(created.status,201);rid=created.body.id;
 assert.equal((await api(pb,room()+'/join',{password:'test-password-live'})).status,200);
 await Promise.all([pa,pb].map(async p=>{await p.goto(base+'/?room='+rid);await p.waitForFunction(()=>document.getElementById('connection').textContent.includes('已建立')&&document.getElementById('count').textContent==='2 人在线')}));
 // Keep native createWritable/OPFS I/O; replace only the platform-specific save dialog.
 await pb.evaluate(opfsPicker);
},{timeout:60000});
after(async()=>{await browser?.close();app?.kill('SIGTERM');turn?.kill('SIGTERM');if(app&&app.exitCode===null)await new Promise(r=>app.once('exit',r));if(temp)rmSync(temp,{recursive:true,force:true});assert.deepEqual(errors,[])});

afterEach(async t=>{
 if(t.error)for(const p of [pa,pb])if(p)console.error('Live diagnostic',await p.evaluate(()=>({status:document.querySelector('#liveStatus')?.textContent, connections: window.livePCs.map(p=>p.connectionState)})).catch(()=>null));
 for(const p of [pa,pb])if(p)await close(p).catch(()=>{});
});

test('private room signal isolation, explicit acceptance and cancellation',async()=>{
 assert.equal((await api(pc,room()+'/live-relay',{})).status,403);
 assert.equal((await api(pa,'/api/r/lobby/live-relay',{})).status,503);
 await openTool(pa,'#liveScreenMenu');await pa.locator('#liveStart').click();await pb.locator('#liveAccept').waitFor();
 assert.equal(await pb.evaluate(()=>window.livePCs.length),0);assert.equal(await pc.locator('#liveDialog').isVisible(),false);await pb.locator('#liveCancel').click();await dialogStatus(pa,'对方已拒绝');await close(pa);
});

async function offerBytes(name, buffer, mode='direct'){
 await openTool(pa,'#liveFileMenu');await pa.locator('#liveMode').selectOption(mode);
 await pa.locator('#liveFile').setInputFiles({name,mimeType:'application/octet-stream',buffer});
 await openSession(pa);await pb.locator('#liveSave').waitFor({timeout:20000});
}
const opfsPicker=()=>{window.showSaveFilePicker=async({suggestedName})=>(await navigator.storage.getDirectory()).getFileHandle(suggestedName,{create:true})};

test('a dismissed old picker must not cancel a new transfer', {timeout:55000}, async()=>{
 await pb.evaluate(()=>{window.showSaveFilePicker=()=>new Promise((_,reject)=>{window.rejectOldPicker=reject})});
 try{
  await offerBytes('old.bin',Buffer.from('old'));await pb.locator('#liveSave').click();
  await pb.waitForFunction(()=>typeof window.rejectOldPicker==='function');
  await close(pa);await dialogStatus(pb,'已拒绝或结束');await close(pb);
  await offerBytes('new.bin',Buffer.from('new'));
  await pb.evaluate(async()=>{window.rejectOldPicker(new DOMException('用户取消','AbortError'));await new Promise(r=>setTimeout(r,0))});
  assert.equal(await pb.locator('#liveSave').isVisible(),true);
  await pb.evaluate(opfsPicker);await pb.locator('#liveSave').click();await dialogStatus(pa,'对方已保存');
 }finally{await pb.evaluate(opfsPicker)}
});

test('saved file remains confirmed locally if the final acknowledgement cannot be sent', {timeout:40000},async()=>{
 const name='ack-lost.bin', input=Buffer.from('saved even if peer cannot be notified');
 await pb.evaluate(()=>{
  window.liveOriginalSend=RTCDataChannel.prototype.send;
  RTCDataChannel.prototype.send=function(data){
   if(typeof data==='string'&&JSON.parse(data).op==='done')throw new DOMException('test connection closed','InvalidStateError');
   return window.liveOriginalSend.call(this,data);
  };
 });
 try{
  await offerBytes(name,input);await pb.locator('#liveSave').click();await dialogStatus(pb,'已保存 '+name);
  const actual=await pb.evaluate(async name=>{const f=await (await (await navigator.storage.getDirectory()).getFileHandle(name)).getFile();return f.text()},name);
  assert.equal(actual,input.toString());
  assert.equal((await pa.locator('#liveStatus').textContent()).includes('对方已保存'),false);
 }finally{await pb.evaluate(()=>{RTCDataChannel.prototype.send=window.liveOriginalSend;delete window.liveOriginalSend})}
});

for(const mode of ['direct','relay'])test(`${mode}: interrupted write preserves destination and can be restarted`,{skip:mode==='relay'&&!relay,timeout:65000},async()=>{
 const name='interrupted.'+mode;
 await pb.evaluate(async name=>{
  const handle=await (await navigator.storage.getDirectory()).getFileHandle(name,{create:true});
  const initial=await handle.createWritable();await initial.write('original');await initial.close();
  window.showSaveFilePicker=async()=>({createWritable:async()=>{
   const writer=await handle.createWritable();return {
    write:async data=>{await writer.write(data);window.liveWriteStarted=true;await new Promise(r=>{window.releaseLiveWrite=r})},
    abort:async()=>{await writer.abort();window.liveWriteAborted=true}, close:()=>writer.close()
   };
  }});
 },name);
 const input=randomBytes(1024*1024+29);
 try{
  await offerBytes(name,input,mode);await pb.locator('#liveSave').click();await pb.waitForFunction(()=>window.liveWriteStarted===true);
  await pb.evaluate(()=>window.livePCs.at(-1).close());
  await pb.waitForFunction(()=>window.liveWriteAborted===true);await dialogStatus(pb,'传输连接已结束');await pb.evaluate(()=>window.releaseLiveWrite?.());
  const read=()=>pb.evaluate(async name=>{const f=await (await (await navigator.storage.getDirectory()).getFileHandle(name)).getFile();return f.text()},name);
  assert.equal(await read(),'original');
  await pb.evaluate(opfsPicker);await close(pb);await close(pa);
  await offerBytes(name,input,mode);await pb.locator('#liveSave').click();await dialogStatus(pa,'对方已保存');
  const saved=await pb.evaluate(async name=>{const f=await (await (await navigator.storage.getDirectory()).getFileHandle(name)).getFile();return [f.size,[...new Uint8Array(await crypto.subtle.digest('SHA-256',await f.arrayBuffer()))].map(x=>x.toString(16).padStart(2,'0')).join('')]},name);
  assert.deepEqual(saved,[input.length,createHash('sha256').update(input).digest('hex')]);
 }finally{await pb.evaluate(()=>{window.releaseLiveWrite?.();delete window.liveWriteStarted;delete window.liveWriteAborted});await pb.evaluate(opfsPicker)}
});

for(const mode of ['direct','relay'])test(`${mode}: streaming byte-for-byte file and no persisted chat attachment`,{skip:mode==='relay'&&!relay,timeout:120000},async()=>{
 const size=mode==='direct'?64*1024*1024+23:2*1024*1024+19;
 const filename='unknown-format.'+mode;const origin=join(temp,filename);
 const input=await open(origin,'w');const hash=createHash('sha256');for(let at=0;at<size;){const part=randomBytes(Math.min(1024*1024,size-at));await input.write(part);hash.update(part);at+=part.length}await input.close();
 await openTool(pa,'#liveFileMenu');await pa.locator('#liveMode').selectOption(mode);await pa.locator('#liveFile').setInputFiles(origin);await openSession(pa);await pb.locator('#liveSave').waitFor({timeout:20000});
 const pair=await pb.evaluate(async()=>{const stats=await window.livePCs.at(-1).getStats();const tr=[...stats.values()].find(v=>v.type==='transport'&&v.selectedCandidatePairId);const v=stats.get(tr.selectedCandidatePairId);return [stats.get(v.localCandidateId).candidateType,stats.get(v.remoteCandidateId).candidateType]});
 if(mode==='relay')assert.deepEqual(pair,['relay','relay']);else assert.equal(pair.includes('relay'),false);
 await pb.locator('#liveSave').click();await dialogStatus(pa,'对方已保存',90000);await dialogStatus(pb,'已保存');
 const result=await pb.evaluate(async name=>{const file=await (await (await navigator.storage.getDirectory()).getFileHandle(name)).getFile();const h=await crypto.subtle.digest('SHA-256',await file.arrayBuffer());return [file.size,[...new Uint8Array(h)].map(x=>x.toString(16).padStart(2,'0')).join('')]},filename);assert.deepEqual(result,[size,hash.digest('hex')]);
 assert.equal((await api(pa,room()+'/history')).body.messages.length,0);
 await close(pa);await close(pb);
});

for(const mode of ['direct','relay'])test(`${mode}: real desktop screen-capture API sends live video and stops on demand`,{skip:!desktop||(mode==='relay'&&!relay),timeout:45000},async()=>{
 const page=await pa.context().newPage();await page.setContent('<title>Live QA source</title><h1>Live screen capture QA</h1><p>Virtual desktop Chromium tab</p>');await pa.bringToFront();
 await openTool(pa,'#liveScreenMenu');await pa.locator('#liveMode').selectOption(mode);await openSession(pa);await pa.bringToFront();await pa.locator('#liveCapture').click();
 await pb.waitForFunction(()=>{const v=document.getElementById('liveVideo');return v.videoWidth>0&&v.currentTime>0});
 await pa.locator('#liveCancel').click();await dialogStatus(pb,'已拒绝或结束');assert.equal(await pb.locator('#liveVideo').isVisible(),false);await close(pb);await page.close();
});
