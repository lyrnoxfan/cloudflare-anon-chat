import {chromium} from 'playwright';
import {execFileSync} from 'node:child_process';
import {readFileSync,writeFileSync,mkdirSync} from 'node:fs';
import {createHash,randomBytes} from 'node:crypto';
import assert from 'node:assert/strict';
const serial=process.env.ANDROID_SERIAL||'emulator-5554', pkg='com.lyrnox.qingliao.qa', base='http://127.0.0.1:8000', out=process.env.QA_EVIDENCE||'android/evidence/live-cross';
mkdirSync(out,{recursive:true});
const A=(...a)=>execFileSync(process.env.ANDROID_HOME+'/platform-tools/adb',['-s',serial,...a],{timeout:18000,maxBuffer:8*1024*1024});
const sh=(...a)=>A('shell',...a).toString().trim();
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
function snap(name){writeFileSync(`${out}/${name}.png`,A('exec-out','screencap','-p'));}
function ui(){sh('rm','-f','/sdcard/cross-qa-ui.xml');sh('uiautomator','dump','/sdcard/cross-qa-ui.xml');const xml=sh('cat','/sdcard/cross-qa-ui.xml');writeFileSync(`${out}/latest.xml`,xml);return [...xml.matchAll(/<node\b[^>]+>/g)].map(x=>Object.fromEntries([...x[0].matchAll(/([\w-]+)="([^"]*)"/g)].map(y=>[y[1],y[2]])));}
async function find(text,attr='text',timeout=60000){const end=Date.now()+timeout;while(Date.now()<end){try{const n=ui().find(n=>typeof text==='string'?n[attr]===text:text.test(n[attr]||''));if(n)return n}catch(e){console.error('UI sample',e.message.split('\n')[0]);}await sleep(900);}throw Error('Missing UI '+text+' in '+attr);}
function tap(n){const [a,b,c,d]=n.bounds.match(/\d+/g).map(Number);sh('input','tap',String((a+c)>>1),String((b+d)>>1));}
async function click(text,attr){tap(await find(text,attr));}
const type=s=>sh('input','text',s);
const back=()=>sh('input','keyevent','4');
const hideIme=()=>{if(/mInputShown=true/.test(sh('dumpsys','input_method')))back();};
const sha=b=>createHash('sha256').update(b).digest('hex');
const browser=await chromium.launch({headless:true,args:['--no-sandbox','--no-proxy-server','--disable-features=WebRtcHideLocalIpsWithMdns','--allow-loopback-in-peer-connection']});
const page=await browser.newPage();
const signals=[];page.on('websocket',ws=>{for(const [event,direction] of [['framesent','send'],['framereceived','receive']])ws.on(event,f=>{try{const v=JSON.parse(String(f.payload));if(v.type==='live')signals.push({at:new Date().toISOString(),direction,type:v.type,op:v.op,kind:v.kind,key:v.key,from:v.from,to:v.to,sdpLength:v.sdp?.length});}catch{}});});
await page.addInitScript(()=>{const P=RTCPeerConnection;window.qaPeers=[];window.RTCPeerConnection=class extends P{constructor(...a){super(...a);window.qaPeers.push(this);}}});
const api=async(url,data)=>page.evaluate(async({url,data})=>{const r=await fetch(url,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(data)});return {status:r.status,body:await r.json()}},{url,data});
const webStatus=(text,timeout=42000)=>page.waitForFunction(s=>document.querySelector('#liveStatus').textContent.includes(s),text,{timeout});
const stats=()=>page.evaluate(async()=>{const pc=window.qaPeers.at(-1);if(!pc)return null;const s=await pc.getStats();const t=[...s.values()].find(x=>x.type==='transport'&&x.selectedCandidatePairId), p=t&&s.get(t.selectedCandidatePairId);return {ice:pc.iceConnectionState,dtls:t?.dtlsState,candidatePair:p&&[s.get(p.localCandidateId)?.candidateType,s.get(p.remoteCandidateId)?.candidateType],data:[...s.values()].filter(x=>x.type==='data-channel').map(x=>[x.state,x.bytesSent,x.bytesReceived])};});
const waitWebIn=()=>page.waitForFunction(()=>document.querySelector('#connection').textContent.includes('已建立'));
const menu=async label=>{await click('更多房间操作','content-desc');await click(label);};
const fileMenu='大文件直传';
try{
 await page.goto(base);await page.locator('#nickname').fill('QABrowser');await page.locator('#entryForm button').click();await waitWebIn();
 const pw='isolated-test-only';const {status,body}=await api('/api/rooms',{name:'AndroidBrowserQA',password:pw});assert.equal(status,201);
 await page.goto(base+'/?room='+body.id);await waitWebIn();
 A('reverse','tcp:8000','tcp:8000');
 sh('input','keyevent','82');
 sh('am','start','-W','-n',pkg+'/com.lyrnox.qingliao.MainActivity');
 await click('昵称','content-desc');type('QAAndroid');hideIme();await click('进入聊天');await find('消息内容','content-desc');
 await menu('通过房号加入');
 let nodes=ui().filter(x=>x.class==='android.widget.EditText');assert.equal(nodes.length,2);snap('00-join-dialog');tap(nodes[0]);type(body.id);nodes=ui().filter(x=>x.class==='android.widget.EditText');assert.equal(nodes.length,2);tap(nodes[1]);type(pw);hideIme();snap('00-join-filled');await click('加入房间');
 await page.waitForFunction(()=>document.querySelector('#count').textContent==='2 人在线',null,{timeout:60000});
 console.log('PASS Android and Chromium joined isolated private Worker room');
 await menu(fileMenu);await find('请选择文件，仅对方在线时可接收');snap('01-native-ready');
 await page.locator('#moreToggle').click();await page.locator('#liveFileMenu').click();
 const input=randomBytes(512*1024+29), name='web-to-android.bin';
 await page.locator('#liveFile').setInputFiles({name,mimeType:'application/octet-stream',buffer:input});
 await page.locator('#liveStart').click();await click('接受邀请');console.log('ACCEPT Android; await ICE and metadata');
 await find('选择保存位置', 'text',50000);const rtc=await stats();assert.ok(['connected','completed'].includes(rtc.ice));assert.equal(rtc.dtls,'connected');assert.ok(rtc.candidatePair?.length===2&&rtc.candidatePair.every(x=>x&&x!=='relay'));console.log('ICE ANDROID',JSON.stringify(rtc));await click('选择保存位置');
 const save=await find(/^(保存|SAVE|Save)$/);snap('02-android-system-save');tap(save);
 await webStatus('对方已保存',70000);await find(/已保存.*web-to-android/); 
 const path=sh('ls','/sdcard/Download/'+name);const bytes=A('exec-out','cat',path);assert.equal(bytes.length,input.length);assert.equal(sha(bytes),sha(input));
 console.log('PASS browser→Android real DataChannel, Android SAF, size='+bytes.length+' SHA256='+sha(bytes),JSON.stringify(rtc));snap('03-native-saved');
 await page.locator('#liveCancel').click();
 await page.evaluate(()=>{window.showSaveFilePicker=async({suggestedName})=>(await navigator.storage.getDirectory()).getFileHandle(suggestedName,{create:true});});
 await click('选择接收者与文件');await click(/^QABrowser · #/);await click(name);
 await page.locator('#liveAccept').click();await page.locator('#liveSave').waitFor({state:'visible',timeout:75000});await page.locator('#liveSave').click();await webStatus('已保存');
 const hash=await page.evaluate(async name=>{const f=await(await(await navigator.storage.getDirectory()).getFileHandle(name)).getFile();return [f.size,[...new Uint8Array(await crypto.subtle.digest('SHA-256',await f.arrayBuffer()))].map(x=>x.toString(16).padStart(2,'0')).join('')]},name);
 assert.deepEqual(hash,[input.length,sha(input)]);console.log('PASS Android→browser real DataChannel, Android SAF open, browser OPFS',hash,JSON.stringify(await stats()));
 await page.locator('#liveCancel').click();back();await menu('共享 Android 屏幕');await click('邀请网页端观看');await click(/^QABrowser · #/);await page.locator('#liveAccept').click();await click('选择要共享的内容');const allow=await find(/^(立即开始|START NOW|Start now)$/);snap('04-android-projection');tap(allow);
 await page.waitForFunction(()=>{const v=document.querySelector('#liveVideo');return v.videoWidth>0&&v.currentTime>0},null,{timeout:65000});
 console.log('PASS Android MediaProjection to browser',await page.locator('#liveVideo').evaluate(v=>[v.videoWidth,v.videoHeight,v.currentTime]),JSON.stringify(await stats()));await page.screenshot({path:out+'/05-web-screen.png'});
 await click('立即停止屏幕共享');await webStatus('已拒绝或结束');assert.equal(await page.locator('#liveVideo').isVisible(),false);console.log('PASS native stop hides remote screen');
}catch(e){console.error(e);try{snap('failure-android');await page.screenshot({path:out+'/failure-web.png'});console.error('WEB',await page.locator('#liveStatus').textContent(),JSON.stringify(await stats()));}catch{}process.exitCode=1;}
finally{writeFileSync(out+'/web-signals.json',JSON.stringify(signals,null,2));await browser.close();try{writeFileSync(out+'/android-logcat.txt',A('logcat','-d','-t','500'));}catch{}try{A('reverse','--remove','tcp:8000')}catch{}}
