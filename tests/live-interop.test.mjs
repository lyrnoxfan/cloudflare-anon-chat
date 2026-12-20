import {test,after} from 'node:test';
import assert from 'node:assert/strict';
import {spawn} from 'node:child_process';
import {createInterface} from 'node:readline';
import {randomBytes,createHash} from 'node:crypto';
import {LiveTools} from '../public/live.js';

// Host-only protocol/I/O interoperability. Uses production Java Activity methods and
// production JS methods. Does NOT exercise JNI/RTC, Android lifecycle, SAF or devices.
const elements=new Map();
globalThis.document={getElementById:id=>{if(!elements.has(id))elements.set(id,{hidden:false,textContent:'',srcObject:null});return elements.get(id)}};
globalThis.window={showSaveFilePicker:null};
const child=spawn('java',['-cp',process.env.LIVE_INTEROP_CP,'com.lyrnox.qingliao.LiveInteropHost']);
let pending=[];let diagnostics='';child.stderr.on('data',s=>diagnostics+=s);
createInterface({input:child.stdout}).on('line',line=>{const callback=pending.shift();if(callback)callback(JSON.parse(line))});
const host=async cmd=>{const result=await new Promise((resolve,reject)=>{pending.push(resolve);child.stdin.write(JSON.stringify(cmd)+'\n',e=>{if(e)reject(e)})});assert.equal(result.fatal,undefined,diagnostics);return result};
const b64=data=>Buffer.from(data).toString('base64');
const hash=data=>createHash('sha256').update(data).digest('hex');
const wire=data=>({op:'packet',binary:typeof data!=='string',data:b64(typeof data==='string'?Buffer.from(data):new Uint8Array(data))});
const decode=msg=>msg.binary?Uint8Array.from(Buffer.from(msg.data,'base64')).buffer:Buffer.from(msg.data,'base64').toString();
function web(direction,data,name='unknown.自定义🧪'){
 const tools=Object.create(LiveTools.prototype),queue=[];let chunks=[],saved=false,aborted=false;
 tools.draw=()=>{};tools.signal=()=>{};
 const s={direction,kind:'file',mode:'direct',phase:direction==='send'?'meta':'answering',offset:0,ack:0,dc:{send:v=>queue.push(v),close(){},bufferedAmount:0},file:new Blob([data])};
 Object.defineProperty(s.file,'name',{value:name});tools.active=s;
 const writer={async write(v){chunks.push(Buffer.from(v))},async close(){saved=true},async abort(){aborted=true;chunks=[]}};
 window.showSaveFilePicker=async()=>({createWritable:async()=>writer});
 return {tools,s,queue,content:()=>Buffer.concat(chunks),saved:()=>saved,aborted:()=>aborted};
}
after(async()=>{child.stdin.end();await new Promise(resolve=>child.on('exit',resolve))});

for(const size of [0,1,16383,16384,16385,524288+37,2*1024*1024+19])for(const direction of ['Android→web','web→Android'])test(`${direction}: ${size} bytes`,{timeout:20000},async()=>{
 const input=randomBytes(size),w=web(direction==='Android→web'?'receive':'send',input);
 let native=await host({op:'init',sending:direction==='Android→web',data:b64(input),name:w.s.file.name});
 if(direction==='Android→web'){
  for(const m of native.messages)await w.tools.fileMessage(w.s,decode(m));
  assert.equal(w.s.phase,'save');await w.tools.save(w.s);
 }else{
  native=await host(wire(JSON.stringify({op:'file',name:w.s.file.name,size})));
  assert.equal(native.phase,'save');native=await host({op:'save'});
 }
 for(let rounds=0;rounds<1000;rounds++){
  if(direction==='Android→web'){
   while(w.queue.length){native=await host(wire(w.queue.shift()));assert.equal(native.error,undefined);}
   if(!native.active)break;
   native=await host({op:'tick'});assert.equal(native.error,undefined);
   for(const m of native.messages)await w.tools.fileMessage(w.s,decode(m));
   if(w.s.phase==='completed'){while(w.queue.length){native=await host(wire(w.queue.shift()));assert.equal(native.error,undefined);}break;}
  }else{
   for(const m of native.messages)await w.tools.fileMessage(w.s,decode(m));
   await w.tools.pump(w.s);
   const messages=w.queue.splice(0);let replies=[];
   for(const m of messages){native=await host(wire(m));assert.equal(native.error,undefined);replies.push(...native.messages);}
   native.messages=replies;
   if(native.phase==='saved'){for(const m of replies)await w.tools.fileMessage(w.s,decode(m));break;}
  }
 }
 if(direction==='Android→web'){assert.equal(w.saved(),true);assert.equal(w.s.phase,'completed');assert.equal(native.active,false);assert.equal(hash(w.content()),hash(input));}
 else{assert.equal(native.phase,'saved');assert.equal(w.tools.active,null);assert.equal(hash(Buffer.from(native.output,'base64')),hash(input));}
 console.log(JSON.stringify({direction,size,sha256:hash(input)}));
 clearTimeout(w.s.timer);
});

test('web→Android: truncated end and oversized chunk are rejected; cancel then fresh transfer is isolated',async()=>{
 await host({op:'init',sending:false});await host(wire('{"op":"file","name":"x","size":3}'));await host({op:'save'});
 let n=await host(wire(Uint8Array.from([1,2]).buffer));assert.equal(n.written,2);
 n=await host(wire('{"op":"end"}'));assert.equal(n.active,false);
 n=await host({op:'cancel'});assert.equal(n.active,false);
 n=await host({op:'init',sending:false});assert.equal(n.written,0);assert.equal(n.output,'');
 await host(wire('{"op":"file","name":"x","size":1}'));await host({op:'save'});
 n=await host(wire(Uint8Array.from([1,2]).buffer));assert.equal(n.active,false);assert.equal(n.written,0);await host({op:'cancel'});
});

test('Android sender rejects duplicate or future ACK supplied by a web peer',async()=>{
 await host({op:'init',sending:true,name:'x',data:b64('abc')});await host(wire('{"op":"ready"}'));await host({op:'tick'});
 assert.equal((await host(wire('{"op":"ack","offset":2}'))).error,undefined);
 assert.equal((await host(wire('{"op":"ack","offset":2}'))).active,false);
 await host({op:'init',sending:true,name:'x',data:b64('abc')});await host(wire('{"op":"ready"}'));await host({op:'tick'});
 const n=await host(wire('{"op":"ack","offset":4}'));assert.equal(n.active,false);
});

test('native receiver preserves saved state when done send fails',async()=>{
 await host({op:'init',sending:false});await host(wire('{"op":"file","name":"x","size":3}'));await host({op:'save'});await host(wire(Uint8Array.from([1,2,3]).buffer));await host({op:'failDone'});
 const n=await host(wire('{"op":"end"}'));assert.equal(n.active,false);assert.equal(n.phase,'saved');assert.equal(n.output,b64([1,2,3]));await host({op:'cancel'});
});


test('native channel ingress rejects a >16 KiB chunk before writing',async()=>{
 await host({op:'init',sending:false});await host(wire('{"op":"file","name":"x","size":32768}'));await host({op:'save'});
 const n=await host(wire(new Uint8Array(16385).buffer));assert.equal(n.active,false);assert.equal(n.written,0);
});

test('web metadata above 4 GiB is represented as a long without allocating the file',async()=>{
 await host({op:'init',sending:false});let n=await host(wire('{"op":"file","name":"x","size":4294967319}'));assert.equal(n.phase,'save');assert.equal(n.active,true);await host({op:'cancel'});
 for(const size of ['"42"','0.5','9007199254740992']){await host({op:'init',sending:false});n=await host(wire('{"op":"file","name":"x","size":'+size+'}'));assert.equal(n.active,false);}
});
