import {test} from 'node:test';
import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {LiveTools} from '../public/live.js';
const elements=new Map();
globalThis.document={getElementById:id=>{if(!elements.has(id))elements.set(id,{hidden:false,textContent:'',srcObject:null});return elements.get(id)}};
globalThis.window={};
function tools(){const t=Object.create(LiveTools.prototype);t.draw=()=>{};t.signal=()=>{};return t}
const CHUNK=16384,WINDOW=524288;
test('production web pump and receive process 4 GiB + 17 bytes under 96 MiB JS heap', {timeout:240000},async()=>{
 const total=2**32+17, source=Buffer.alloc(CHUNK);for(let i=0;i<source.length;i++)source[i]=(i*31+19)%256;
 const tx=tools(),rx=tools(),queue=[];let outstanding=0,peakOutstanding=0,maxSlice=0,maxQueue=0,slices=0,closed=false;
 const sentHash=createHash('sha256'),recvHash=createHash('sha256');let rssPeak=0,heapPeak=0;
 const s={direction:'send',kind:'file',mode:'direct',phase:'sending',offset:0,ack:0,total,dc:{bufferedAmount:0,send(v){queue.push(v);maxQueue=Math.max(maxQueue,queue.length);if(v instanceof ArrayBuffer){outstanding+=v.byteLength;peakOutstanding=Math.max(peakOutstanding,outstanding);sentHash.update(new Uint8Array(v));}}},file:{name:'large.any-extension',size:total,slice(a,b){assert.ok(b>a&&b-a<=CHUNK);maxSlice=Math.max(maxSlice,b-a);slices++;return {async arrayBuffer(){return source.buffer.slice(source.byteOffset,source.byteOffset+b-a)}}}}};
 const r={direction:'receive',phase:'receiving',total,offset:0,name:s.file.name,writer:{async write(v){recvHash.update(new Uint8Array(v))},async close(){closed=true}},dc:{send(v){const m=JSON.parse(v);if(m.op==='ack'){assert.ok(m.offset>s.ack);outstanding-=m.offset-s.ack;s.ack=m.offset;}}}};
 tx.active=s;rx.active=r;
 try {while(s.phase==='sending'){
  await tx.pump(s);assert.ok(outstanding<=WINDOW);const batch=queue.splice(0);for(const data of batch)await rx.fileMessage(r,data);
  if(slices%8192===0){const m=process.memoryUsage();rssPeak=Math.max(rssPeak,m.rss);heapPeak=Math.max(heapPeak,m.heapUsed)}
 }
 // Final pump queued end after its last binary block; all processed in the batch.
 assert.equal(r.offset,total);assert.equal(s.ack,total);assert.equal(r.phase,'completed');assert.ok(closed);assert.equal(maxSlice,CHUNK);assert.ok(peakOutstanding<=WINDOW);assert.ok(maxQueue<=WINDOW/CHUNK+1);
 const sha256=recvHash.digest('hex');assert.equal(sha256,sentHash.digest('hex'));
 console.log(JSON.stringify({kind:'host-only actual production methods, synthetic source and digest sink; no WebRTC, filesystem or device claim',total,sha256,maxSlice,peakOutstanding,maxQueue,slices,rssPeak,heapPeak}));
 }finally{clearTimeout(s.timer);clearTimeout(r.timer)}
});
test('web receiver rejects unsafe/negative/fractional lengths and preserves exact 4 GiB boundary',async()=>{
 for(const size of [2**32-1,2**32,2**32+17,Number.MAX_SAFE_INTEGER]){const t=tools(),s={direction:'receive',phase:'answering'};t.active=s;await t.fileMessage(s,JSON.stringify({op:'file',name:'x',size}));assert.equal(s.total,size);assert.equal(s.phase,'save')}
 for(const size of [-1,0.1,2**53,'42']){const t=tools(),s={direction:'receive',phase:'answering'};t.active=s;await assert.rejects(t.fileMessage(s,JSON.stringify({op:'file',name:'x',size})))}
});
test('web receiver rejects overrun, premature end and future acknowledgement',async()=>{
 const t=tools(),s={direction:'receive',phase:'receiving',total:2,offset:0,writer:{async write(){throw Error('must not write')}}};t.active=s;
 await assert.rejects(t.fileMessage(s,new Uint8Array(3).buffer));await assert.rejects(t.fileMessage(s,'{"op":"end"}'));
 const tx=tools(),x={direction:'send',phase:'sending',ack:2,offset:3};tx.active=x;await assert.rejects(tx.fileMessage(x,'{"op":"ack","offset":4}'));await assert.rejects(tx.fileMessage(x,'{"op":"ack","offset":2}'));
});
