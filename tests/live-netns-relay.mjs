import assert from 'node:assert/strict';
import {chromium} from 'playwright';
import {spawn,execFileSync} from 'node:child_process';
import {createHash,randomBytes} from 'node:crypto';
import {mkdirSync,writeFileSync,createWriteStream,readFileSync,readdirSync,statSync} from 'node:fs';
import {open} from 'node:fs/promises';
import {join} from 'node:path';
const out=process.env.OUT, config='android/qa-fixture/wrangler.local.json', persist=join(out,'state'), cli='node_modules/wrangler/bin/wrangler.js';
const bases=['https://10.251.1.1:8793','https://10.251.2.1:8793'];
const processes=[],browsers=[],pages=[];let memoryTimer;const mem=[];
const cleanupEvents=[];
async function boundedClose(browser,index){
 let timer;const event={stage:'browser',index};
 try{await Promise.race([browser.close(),new Promise((_,reject)=>{timer=setTimeout(()=>reject(Error('CDP close timeout')),5000)})]);event.closed=true}
 catch(e){event.error=String(e)}finally{clearTimeout(timer);cleanupEvents.push(event)}
}
function signalGroup(p,signal){try{execFileSync('sudo',['kill',`-${signal}`,'--',`-${p.pid}`],{stdio:'pipe'});return true}catch{return false}}
async function stopGroup(p){
 const event={stage:'process-group',name:p.testName,pid:p.pid};
 const exited=new Promise(r=>p.once('close',r));
 event.termSent=signalGroup(p,'TERM');
 let timer;await Promise.race([exited,new Promise(r=>{timer=setTimeout(r,5000)})]);clearTimeout(timer);
 try{execFileSync('sudo',['kill','-0','--',`-${p.pid}`],{stdio:'pipe'});event.escalated=true;signalGroup(p,'KILL')}catch{event.escalated=false}
 await Promise.race([exited,new Promise(r=>{timer=setTimeout(r,3000)})]);clearTimeout(timer);
 p.stdout.destroy();p.stderr.destroy();event.exitCode=p.exitCode;event.signalCode=p.signalCode;
 cleanupEvents.push(event);
}
function processLog(cmd,args,name){const p=spawn(cmd,args,{env:{...process.env,WRANGLER_SEND_METRICS:'false'},stdio:['ignore','pipe','pipe'],detached:true});p.testName=name;const log=createWriteStream(join(out,name));p.stdout.pipe(log);p.stderr.pipe(log);processes.push(p);return p}
const pause=ms=>new Promise(r=>setTimeout(r,ms));
async function api(p,url,data){return p.evaluate(async({url,data})=>{const r=await fetch(url,data===undefined?{}:{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(data)});return {status:r.status,body:await r.json()}},{url,data})}
let file;
try{
 mkdirSync(out,{recursive:true});
 execFileSync(process.execPath,[cli,'d1','migrations','apply','chat','--local','--config',config,'--persist-to',persist],{stdio:'pipe'});
 const secret=randomBytes(32).toString('hex'), auth=randomBytes(32).toString('hex');
 processLog('strace',['-ff','-o',join(out,'turn-syscalls'),'-e','trace=%file,write,pwrite64,fsync,fdatasync,msync','-e','raw=write,pwrite64','turnserver','-n','--no-cli','--no-tls','--no-dtls','--no-tcp-relay','--listening-ip=10.251.1.1','--listening-ip=10.251.2.1','--relay-ip=10.251.1.1','--listening-port=3493','--min-port=55800','--max-port=55850','--realm=isolated.test','--use-auth-secret',`--static-auth-secret=${auth}`,'--userdb=:memory:','--no-stdout-log','--simple-log','--log-file=/dev/null','--no-multicast-peers','--relay-threads=1','--pidfile=/dev/shm/ql-stream-turn.pid'],'turn-process.txt');
 processLog(process.execPath,[cli,'dev','--local','--ip','0.0.0.0','--port','8793','--config',config,'--persist-to',persist,'--local-protocol','https','--https-cert-path',process.env.TLS_CERT,'--https-key-path',process.env.TLS_KEY,'--var',`APP_SECRET:${secret}`,'--var','LIVE_RELAY_ENABLED:true','--var','LIVE_TURN_URL:turn:10.251.1.1:3493?transport=udp','--var',`LIVE_TURN_SECRET:${auth}`],'worker.txt');
 let ready=false;for(let i=0;i<60;i++){try{if(execFileSync('curl',['--insecure','--silent','--fail',bases[0]],{stdio:'pipe'}).length){ready=true;break}}catch{}await pause(500)}assert.ok(ready,'local Worker did not start');
 const errors=[];
 for(let i=0;i<2;i++){
  const server=processLog('sudo',['ip','netns','exec',`ql-stream-${i===0?'a':'b'}`,'sudo','-u','user','env','HOME=/home/user',process.execPath,'tests/live-netns-browser-server.mjs',bases[i]],`browser-${i}.txt`);
  const endpoint=await new Promise((resolve,reject)=>{let text='';const timer=setTimeout(()=>reject(Error('browser server startup timeout')),20000);server.stdout.on('data',b=>{text+=b;const m=text.match(/BROWSER_ENDPOINT (http:\/\/[^\s]+)/);if(m){clearTimeout(timer);resolve(m[1].replace('0.0.0.0',`10.251.${i+1}.2`))}});server.once('exit',code=>reject(Error('browser server exit '+code)))});
  const browser=await chromium.connectOverCDP(endpoint);browsers.push(browser);
  const page=await browser.contexts()[0].newPage();pages.push(page);page.on('websocket',w=>{w.on('framesent',v=>{try{const d=JSON.parse(v.payload);if(d.type==='live')console.log('signal',i,'sent',d.op)}catch{}});w.on('framereceived',v=>{try{const d=JSON.parse(v.payload);if(d.type==='live'||d.type==='ready'||d.type==='error')console.log('signal',i,'received',JSON.stringify(d,(k,v)=>['sdp','livePeer'].includes(k)?undefined:v))}catch{}})});page.on('pageerror',e=>errors.push(e.message));
  await page.addInitScript(()=>{const Native=RTCPeerConnection;window.livePCs=[];window.RTCPeerConnection=class extends Native{constructor(v){super(v);window.livePCs.push(this)}};window.maxBuffer=0;window.binaryBytes=0;window.maxChunk=0;const send=RTCDataChannel.prototype.send;RTCDataChannel.prototype.send=function(v){const r=send.call(this,v);if(v instanceof ArrayBuffer){window.maxBuffer=Math.max(window.maxBuffer,this.bufferedAmount);window.maxChunk=Math.max(window.maxChunk,v.byteLength);window.binaryBytes+=v.byteLength;}return r}});
  await page.goto(bases[i]);assert.equal(await page.evaluate(()=>isSecureContext),true);await page.locator('#nickname').fill('隔离网络'+i);await page.locator('#entryForm button').click();await page.waitForFunction(()=>document.getElementById('connection').textContent.includes('已建立'));
 }
 if(process.env.LIVE_RELAY_TEST_FAIL_AFTER_BROWSERS==='1')throw Error('intentional cleanup regression');
 const [pa,pb]=pages;
 console.log('browsers ready');const created=await api(pa,'/api/rooms',{name:'多网段中继验收',password:'stream-test-only'});assert.equal(created.status,201);const rid=created.body.id;
 assert.equal((await api(pb,`/api/r/${rid}/join`,{password:'stream-test-only'})).status,200);
 await Promise.all(pages.map(async(p,i)=>{await p.goto(bases[i]+'/?room='+rid);await p.waitForFunction(()=>document.getElementById('count').textContent==='2 人在线')}));
 const quotaSession=await pb.context().newCDPSession(pb);await quotaSession.send('Storage.overrideQuotaForOrigin',{origin:bases[1],quotaSize:2*1024*1024*1024});console.log('receiver storage quota',await pb.evaluate(()=>navigator.storage.estimate()));
 await pb.evaluate(()=>{window.showSaveFilePicker=async({suggestedName})=>(await navigator.storage.getDirectory()).getFileHandle(suggestedName,{create:true})});
 console.log('room ready');const size=Number(process.env.LIVE_RELAY_TEST_SIZE||512*1024*1024+31);assert.ok(Number.isSafeInteger(size)&&size>0);file=join(out,'source.arbitrary-format');
 const source=await open(file,'w'),expected=createHash('sha256');for(let at=0;at<size;){const b=randomBytes(Math.min(1024*1024,size-at));await source.write(b);expected.update(b);at+=b.length}await source.close();const digest=expected.digest('hex');
 const sourceRss=()=>{try{return execFileSync('ps',['-eo','pid,ppid,rss,comm'],{encoding:'utf8'})}catch{return ''}};
 memoryTimer=setInterval(()=>mem.push({at:Date.now(),processes:sourceRss()}),5000);
 await pa.locator('#moreToggle').click();await pa.locator('#liveFileMenu').click();await pa.locator('#livePeer option').first().waitFor({state:'attached'});await pa.locator('#liveMode').selectOption('relay');const cdp=await pa.context().newCDPSession(pa);const doc=await cdp.send('DOM.getDocument');const input=await cdp.send('DOM.querySelector',{nodeId:doc.root.nodeId,selector:'#liveFile'});await cdp.send('DOM.setFileInputFiles',{nodeId:input.nodeId,files:[file]});await cdp.detach();await pa.locator('#liveStart').click();console.log('offered',await pa.evaluate(()=>({status:document.querySelector('#liveStatus').textContent,file:[...document.querySelector('#liveFile').files].map(v=>({name:v.name,size:v.size})),secure:isSecureContext,crypto:typeof crypto.randomUUID}))); await pb.locator('#liveAccept').click();console.log('accepted');await pb.locator('#liveSave').waitFor({timeout:25000});
 const pair=await pb.evaluate(async()=>{const stats=await window.livePCs.at(-1).getStats(),t=[...stats.values()].find(v=>v.type==='transport'&&v.selectedCandidatePairId),p=stats.get(t.selectedCandidatePairId);return {pair:p,local:stats.get(p.localCandidateId),remote:stats.get(p.remoteCandidateId)}});assert.equal(pair.local.candidateType,'relay');assert.equal(pair.remote.candidateType,'relay');console.log('selected-pair',JSON.stringify(pair));
 const started=Date.now();console.log('saving');await pb.locator('#liveSave').click();await pa.waitForFunction(()=>{const v=document.getElementById('liveStatus').textContent;return v.includes('对方已保存')||v.includes('对方已拒绝')||v.includes('失败')},null,{timeout:400000});assert.ok((await pa.locator('#liveStatus').textContent()).includes('对方已保存'));await pb.waitForFunction(()=>document.getElementById('liveStatus').textContent.includes('已保存'));
 const actual=createHash('sha256');let readBytes=0;await pb.exposeFunction('hashReadback',b64=>{const b=Buffer.from(b64,'base64');readBytes+=b.length;actual.update(b)});
 const savedSize=await pb.evaluate(async name=>{const f=await(await(await navigator.storage.getDirectory()).getFileHandle(name)).getFile();const r=f.stream().getReader();for(;;){const {done,value}=await r.read();if(done)break;let s='';for(let at=0;at<value.length;at+=8192)s+=String.fromCharCode(...value.subarray(at,at+8192));await window.hashReadback(btoa(s))}return f.size},'source.arbitrary-format');
 assert.equal(savedSize,size);assert.equal(readBytes,size);assert.equal(actual.digest('hex'),digest);
 const buffers=await pa.evaluate(()=>({maxBuffer,binaryBytes,maxChunk}));writeFileSync(join(out,'integrity-checkpoint.json'),JSON.stringify({size,sha256:digest,savedSize,readBytes,buffers,elapsedMs:Date.now()-started},null,2));assert.equal(buffers.binaryBytes,size);assert.ok(buffers.maxBuffer<=524288+16384);assert.ok(buffers.maxChunk<=16384);
 const history=await api(pa,`/api/r/${rid}/history`);assert.equal(history.body.messages.length,0);
 const db=JSON.parse(execFileSync(process.execPath,[cli,'d1','execute','chat','--local','--config',config,'--persist-to',persist,'--json','--command','SELECT (SELECT COUNT(*) FROM uploads) AS uploads,(SELECT COUNT(*) FROM messages) AS messages'],{encoding:'utf8'}));assert.deepEqual(db[0].results[0],{uploads:0,messages:0});
 const r2dir=join(persist,'v3/r2'),r2Files=readdirSync(r2dir,{recursive:true,withFileTypes:true}).filter(x=>x.isFile()&&!/\.sqlite(?:-shm|-wal)?$/.test(x.name));assert.equal(r2Files.length,0);
 const result={environment:'two network namespaces on one Linux host, separate veth/subnets, forwarding disabled; not public TURN or physical devices',size,sha256:digest,savedSize,readBytes,elapsedMs:Date.now()-started,buffers,pair,historyMessages:0,db:db[0].results[0],r2PayloadFiles:0,errors};writeFileSync(join(out,'result.json'),JSON.stringify(result,null,2));assert.deepEqual(errors,[]);console.log(JSON.stringify(result));
}catch(e){for(let i=0;i<pages.length;i++)console.log('failure-state',i,await pages[i].evaluate(()=>({status:document.querySelector('#liveStatus')?.textContent,body:document.body.innerText.slice(-1300)})).catch(()=>null));throw e;}finally{
 clearInterval(memoryTimer);writeFileSync(join(out,'process-memory-samples.json'),JSON.stringify(mem));
 await Promise.all(browsers.map((b,i)=>boundedClose(b,i)));
 await Promise.all(processes.map(stopGroup));
 writeFileSync(join(out,'cleanup-node.json'),JSON.stringify({events:cleanupEvents,activeResources:process.getActiveResourcesInfo()},null,2));
 console.log('NODE_CLEANUP_COMPLETE',JSON.stringify(cleanupEvents));
}
