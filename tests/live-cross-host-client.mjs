import {chromium} from 'playwright';
import {mkdtemp,rm,writeFile,mkdir} from 'node:fs/promises';
import {tmpdir} from 'node:os';import {join} from 'node:path';import {randomBytes,createHash} from 'node:crypto';import assert from 'node:assert/strict';
const role=process.env.ROLE,base=process.env.BASE,room=process.env.ROOM,out=process.env.OUT;
await mkdir(out,{recursive:true});const profile=await mkdtemp(join(tmpdir(),'ql-cross-host-'));
let context;const evidence={role,environment:'independent managed Linux VM, real Internet egress, Chromium; not Android or physical Wi-Fi devices'},errors=[];
async function api(p,url,data){return p.evaluate(async({url,data})=>{const r=await fetch(url,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(data)});return {status:r.status,body:await r.json()}},{url,data})}
async function stats(page){return page.evaluate(async()=>{const pc=window.pcs.at(-1);if(!pc)return null;const all=[...(await pc.getStats()).values()];const transport=all.find(x=>x.type==='transport'&&x.selectedCandidatePairId),pair=all.find(x=>x.id===transport?.selectedCandidatePairId);return {connectionState:pc.connectionState,iceState:pc.iceConnectionState,candidates:all.filter(x=>x.type==='local-candidate'||x.type==='remote-candidate').map(({type,candidateType,address,port,protocol,relayProtocol})=>({type,candidateType,address,port,protocol,relayProtocol})),pair:pair?{...pair,local:all.find(x=>x.id===pair.localCandidateId),remote:all.find(x=>x.id===pair.remoteCandidateId)}:null}})}
try{
 context=await chromium.launchPersistentContext(profile,{headless:true,args:['--no-sandbox','--disable-dev-shm-usage']});const p=await context.newPage();p.on('pageerror',e=>errors.push(e.message));
 await p.addInitScript(()=>{const Native=RTCPeerConnection;window.pcs=[];window.RTCPeerConnection=class extends Native{constructor(v){super(v);window.pcs.push(this)}}});
 await p.goto(base);await p.locator('#nickname').fill('跨网络测试'+role);await p.locator('#entryForm button').click();await p.waitForFunction(()=>document.getElementById('connection').textContent.includes('已建立'));
 let rid=room;if(role==='sender'){const created=await api(p,'/api/rooms',{name:'跨网络隔离验收',password:'cross-host-only-2026'});assert.equal(created.status,201);rid=created.body.id;await writeFile(join(out,'room-id.txt'),rid);console.log('ROOM',rid)}else{const joined=await api(p,`/api/r/${rid}/join`,{password:'cross-host-only-2026'});assert.equal(joined.status,200)}
 await p.goto(base+'/?room='+rid);await p.waitForFunction(()=>document.getElementById('count').textContent==='2 人在线',null,{timeout:90000});
 if(role==='sender'){
  const bytes=randomBytes(1024*1024+31),file=join(out,'cross-network.arbitrary-format');await writeFile(file,bytes);evidence.size=bytes.length;evidence.sha256=createHash('sha256').update(bytes).digest('hex');
  await p.locator('#moreToggle').click();await p.locator('#liveFileMenu').click();await p.locator('#livePeer option').first().waitFor({state:'attached'});await p.locator('#liveMode').selectOption('direct');await p.locator('#liveFile').setInputFiles(file);await p.locator('#liveStart').click();
  await p.waitForFunction(()=>document.getElementById('liveStatus').textContent.includes('对方已保存')||document.getElementById('liveStatus').textContent.includes('连接失败'),null,{timeout:120000});evidence.status=await p.locator('#liveStatus').textContent();evidence.network=await stats(p);assert.ok(evidence.status.includes('对方已保存'));
 }else{
  await p.evaluate(()=>{window.showSaveFilePicker=async({suggestedName})=>(await navigator.storage.getDirectory()).getFileHandle(suggestedName,{create:true})});
  await p.locator('#liveAccept').waitFor({state:'visible',timeout:90000});await p.locator('#liveAccept').click();await p.locator('#liveSave').waitFor({state:'visible',timeout:90000});evidence.network=await stats(p);await p.locator('#liveSave').click();await p.waitForFunction(()=>document.getElementById('liveStatus').textContent.includes('已保存'),null,{timeout:90000});
  Object.assign(evidence,await p.evaluate(async()=>{const f=await(await(await navigator.storage.getDirectory()).getFileHandle('cross-network.arbitrary-format')).getFile();const bytes=await f.arrayBuffer();return {size:f.size,readBytes:bytes.byteLength,sha256:Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',bytes)),b=>b.toString(16).padStart(2,'0')).join('')}}));
 }
 evidence.passed=true;assert.deepEqual(errors,[]);
}catch(e){evidence.passed=false;evidence.failure=String(e);try{const p=context.pages().at(-1);evidence.status=await p.locator('#liveStatus').textContent();evidence.network=await stats(p)}catch{}process.exitCode=1}
finally{evidence.errors=errors;await writeFile(join(out,'result.json'),JSON.stringify(evidence,null,2));console.log(JSON.stringify(evidence));await context?.close();await rm(profile,{recursive:true,force:true});console.log('CROSS_HOST_CLIENT_CLEANUP_COMPLETE')}
