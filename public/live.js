import {identityLabel} from './identity.js';
import {pickSelectedPair,pathLabel} from './live-path.js';
const el=id=>document.getElementById(id);
const CHUNK=16*1024, WINDOW=512*1024;
function checkSdp(s,sdp){
 const media=[...sdp.matchAll(/^m=(\w+)/gm)].map(m=>m[1]);
 if(media.length!==1||media[0]!== (s.kind==='screen'?'video':'application'))throw Error('收到不符合邀请类型的连接');
 const candidates=[...sdp.matchAll(/^a=candidate:.*? typ (\w+)/gm)].map(m=>m[1]);
 if(s.mode==='relay'&&!candidates.includes('relay'))throw Error('中继模式没有可用的 relay 候选：请检查 TURN 配置或改用 P2P 直连');
 if(candidates.some(c=>s.mode==='relay'?c!=='relay':c==='relay'))throw Error('收到的候选与所选连接方式不符，已拒绝');
}
const route=mode=>mode==='relay'?'服务器中继':'P2P 直连';
const bytes=n=>n.toLocaleString('zh-CN')+' 字节';
const filename=name=>name.replace(/[<>:"/\\|?*\u0000-\u001f\u007f\u202a-\u202e\u2066-\u2069]/g,'_').replace(/[. ]+$/,'').slice(0,150)||'download';
export class LiveTools {
 constructor({send,post}){
  this.send=send;this.post=post;this.peers=[];
  el('liveScreenMenu').onclick=()=>this.open('screen');el('liveFileMenu').onclick=()=>this.open('file');
  el('liveStart').onclick=()=>this.start().catch(e=>this.fail(e));
  el('liveAccept').onclick=()=>this.accept().catch(e=>this.fail(e));
  el('liveSave').onclick=()=>{const s=this.active;this.save(s).catch(e=>this.fail(e,s))};
  el('liveCancel').onclick=()=>{this.stop('已结束',true);el('liveDialog').close()};
  el('liveDialog').addEventListener('cancel',()=>this.stop('已结束',true));
 }
 reset(){clearTimeout(this.lease);this.own=null;this.peers=[];this.relay=false;this.stop('聊天室连接已断开',false);this.draw()}
 status(text){el('liveStatus').textContent=text}
 ready(v){this.own=v.livePeer;this.relay=v.liveRelay;clearTimeout(this.lease);const lease=()=>{const left=this.leaseEnd-performance.now();if(left<=0)this.reset();else this.lease=setTimeout(lease,Math.min(left,2147483647))};this.leaseEnd=performance.now()+v.liveLease;lease();this.draw()}
 presence(peers,ownSid){this.peers=(peers||[]).filter(p=>p.id!==ownSid);if(this.active&&!this.peers.some(p=>p.peer===this.active.to))this.stop('对方已断开',false);this.draw()}
 open(kind){el('roomMore').hidden=true;el('moreToggle').setAttribute('aria-expanded','false');if(!this.active){this.kind=kind;this.status(this.own?'双方需要同时在线。':'等待房间连接。')}if(!el('liveDialog').open)el('liveDialog').showModal();this.draw()}
 draw(){const s=this.active,kind=s?.kind||this.kind, setup=!s;el('liveTitle').textContent=kind==='screen'?'屏幕共享':'大文件直传';el('liveSetup').hidden=!setup;el('liveFileLabel').hidden=kind!=='file';el('liveStart').disabled=!this.own||!this.peers.length;el('liveAccept').hidden=s?.phase!=='incoming';el('liveSave').hidden=s?.phase!=='save';el('liveCancel').textContent=s?'结束':'关闭';el('liveRelayOption').disabled=!this.relay;if(!this.relay)el('liveMode').value='direct';
 const list=el('livePeer'), current=list.value;list.replaceChildren();for(const p of this.peers){const item=document.createElement('option');item.value=p.peer;item.textContent=identityLabel(p.nickname,p.id)+' · '+p.peer.slice(0,6);list.append(item)}if(this.peers.some(p=>p.peer===current))list.value=current;
 }
 signal(s,op,extra={}){this.send({type:'live',to:s.to,key:s.key,op,...extra})}
 create(fields){const s={...fields,chain:Promise.resolve(),offset:0,ack:0};this.active=s;s.timer=setTimeout(()=>{if(this.active===s)this.stop('操作超时，请重新发起',true)},90_000);this.draw();return s}
 async start(){if(this.active||!this.own)return;const to=el('livePeer').value,kind=this.kind,mode=el('liveMode').value,file=el('liveFile').files[0];if(!this.peers.some(p=>p.peer===to))return;if(kind==='file'&&!file)throw Error('请先选文件');if(mode==='relay'&&!this.relay)throw Error('房间未启用中继');if(kind==='screen'&&!navigator.mediaDevices?.getDisplayMedia)throw Error('此浏览器不能共享屏幕，请使用桌面浏览器');
  const s=this.create({to,key:crypto.randomUUID(),kind,mode,file,direction:'send',phase:'waiting'});this.status('等待对方接受 · '+route(mode));this.signal(s,'invite',{kind,mode});
 }
 async accept(){const s=this.active;if(s?.phase!=='incoming')return;if(s.kind==='file'&&!window.showSaveFilePicker)throw Error('此浏览器无法流式保存文件，请改用桌面版 Chrome 或 Edge');s.phase='negotiating';this.draw();this.status('正在连接 · '+route(s.mode));this.signal(s,'accept')}
 async event(v){const {from,key,op}=v;const peer=this.peers.find(p=>p.peer===from);if(!peer)return;
  if(op==='invite'){if(this.active){this.signal({to:from,key},'end');return}if(v.mode==='relay'&&!this.relay){this.signal({to:from,key},'end');return}if(!window.RTCPeerConnection)return;
   const s=this.create({to:from,key,kind:v.kind,mode:v.mode,direction:'receive',phase:'incoming'});this.open(v.kind);this.status(`${identityLabel(peer.nickname,peer.id)} 邀请你${s.kind==='screen'?'观看屏幕':'接收文件'} · ${route(s.mode)}`);return;
  }
  const s=this.active;if(!s||s.to!==from||s.key!==key)return;
  if(op==='end'){this.stop('对方已拒绝或结束',false);return}
  if(op==='accept'&&s.phase==='waiting'&&s.direction==='send'){
   if(s.kind==='screen'){s.phase='capture';this.draw();el('liveCapture').hidden=false;el('liveCapture').onclick=()=>this.capture(s).catch(e=>this.fail(e,s));this.status('对方已接受。点击选择要共享的屏幕。');return}
   s.phase='negotiating';await this.offer(s);return;
  }
  if(op==='offer'&&s.phase==='negotiating'&&s.direction==='receive'){
   checkSdp(s,v.sdp);s.phase='answering';const pc=await this.connect(s);if(!pc)return;await pc.setRemoteDescription({type:'offer',sdp:v.sdp});await pc.setLocalDescription(await pc.createAnswer());await this.gather(pc);if(this.active===s){checkSdp(s,pc.localDescription.sdp);this.signal(s,'answer',{sdp:pc.localDescription.sdp})};return;
  }
  if(op==='answer'&&s.phase==='offered'&&s.direction==='send'){checkSdp(s,v.sdp);s.phase='answering';await s.pc.setRemoteDescription({type:'answer',sdp:v.sdp})}
 }
 async capture(s){if(this.active!==s||s.phase!=='capture')return;s.phase='picking';el('liveCapture').hidden=true;const stream=await navigator.mediaDevices.getDisplayMedia({video:true,audio:false});if(this.active!==s){stream.getTracks().forEach(t=>t.stop());return}s.stream=stream;stream.getVideoTracks()[0].addEventListener('ended',()=>{if(this.active===s)this.stop('屏幕共享已停止',true)},{once:true});await this.offer(s)}
 async connect(s){if(!window.RTCPeerConnection)throw Error('浏览器不支持实时直连');const iceServers=s.mode==='relay'?(await this.post('live-relay')).iceServers:[{urls:'stun:stun.cloudflare.com:3478'}];if(this.active!==s)return;
  const pc=s.pc=new RTCPeerConnection({iceTransportPolicy:s.mode==='relay'?'relay':'all',iceServers});
  pc.onicecandidateerror=e=>{if(this.active===s&&!s.iceError&&e.errorCode)s.iceError='ICE '+e.errorCode+(e.errorText?' '+e.errorText:'')};
  pc.onconnectionstatechange=()=>{if(this.active!==s)return;const state=pc.connectionState;if(state==='connected'){const recovered=!!s.drop;clearTimeout(s.drop);s.drop=null;this.path(s);setTimeout(()=>{if(this.active===s)this.path(s)},1500);if(s.kind==='screen'){clearTimeout(s.timer);this.status((s.direction==='send'?'正在共享屏幕':'正在观看屏幕')+' · '+this.route(s))}else if(recovered){if(['receiving','sending','finishing'].includes(s.phase))this.progress(s);else if(s.phase==='save')this.status(`${s.name} · ${bytes(s.total)} · ${route(s.mode)}`);else if(s.phase==='meta')this.status('等待对方选择保存位置')}}
   if(state==='disconnected'&&s.phase!=='completed'){this.status('连接中断，等待恢复…');clearTimeout(s.drop);s.drop=setTimeout(()=>{if(this.active===s)this.stop('连接中断，未完成的接收已取消',true)},8000)}if(state==='failed'||state==='closed')this.stop('连接失败'+(s.iceError?'（'+s.iceError+'）':'')+'，可手动切换连接方式后重试',true)};
  if(s.kind==='file'&&s.direction==='receive')pc.ondatachannel=e=>{if(e.channel.label!=='live-file'||s.dc||e.channel.ordered!==true||e.channel.maxRetransmits!=null||e.channel.maxPacketLifeTime!=null){e.channel.close();return}this.channel(s,e.channel)};
  if(s.kind==='screen'&&s.direction==='receive')pc.ontrack=e=>{if(this.active!==s||e.track.kind!=='video')return;const v=el('liveVideo');if(v.srcObject)return;v.srcObject=new MediaStream([e.track]);v.hidden=false;v.play().catch(()=>{})};
  return pc;
 }
 async offer(s){const pc=await this.connect(s);if(!pc)return;if(s.kind==='file')this.channel(s,pc.createDataChannel('live-file'));else pc.addTransceiver(s.stream.getVideoTracks()[0],{direction:'sendonly'});await pc.setLocalDescription(await pc.createOffer());await this.gather(pc);if(this.active===s){checkSdp(s,pc.localDescription.sdp);s.phase='offered';this.signal(s,'offer',{sdp:pc.localDescription.sdp});this.status('正在连接 · '+route(s.mode))}}
 async gather(pc){if(pc.iceGatheringState==='complete')return;await new Promise(resolve=>{const done=()=>{clearTimeout(timer);pc.removeEventListener('icegatheringstatechange',change);resolve()};const change=()=>{if(pc.iceGatheringState==='complete')done()};const timer=setTimeout(done,15000);pc.addEventListener('icegatheringstatechange',change)})}
 channel(s,dc){s.dc=dc;dc.binaryType='arraybuffer';dc.bufferedAmountLowThreshold=WINDOW/2;
  dc.onopen=()=>{if(this.active!==s)return;if(s.direction==='send'){s.phase='meta';dc.send(JSON.stringify({op:'file',name:s.file.name.slice(0,255),size:s.file.size}));this.status('等待对方选择保存位置')}};
  dc.onbufferedamountlow=()=>this.pump(s).catch(e=>this.fail(e,s));dc.onclose=()=>{if(this.active===s)this.stop('传输连接已结束',true)};
  // Refuse messages beyond the agreed receive window before enqueuing writes.
  dc.onmessage=e=>{if(this.active!==s)return;const data=e.data;if(data instanceof ArrayBuffer){s.pending=(s.pending||0)+data.byteLength;if(data.byteLength<1||data.byteLength>CHUNK||s.pending>WINDOW){this.stop('文件分块无效',true);return}}
   else if(typeof data!=='string'||data.length>1024||((s.controls=(s.controls||0)+1)>16)){this.stop('文件协议无效',true);return}
   s.chain=s.chain.then(async()=>{if(this.active!==s)return;try{await this.fileMessage(s,data)}finally{if(typeof data==='string')s.controls--;else s.pending-=data.byteLength}}).catch(e=>this.fail(e,s));};
 }
 async fileMessage(s,data){const dc=s.dc;
  if(data instanceof ArrayBuffer){if(s.direction!=='receive'||s.phase!=='receiving'||s.offset+data.byteLength>s.total)throw Error('文件大小或接收状态不符');await s.writer.write(data);if(this.active!==s)return;s.offset+=data.byteLength;dc.send(JSON.stringify({op:'ack',offset:s.offset}));this.progress(s);return}
  const v=JSON.parse(data);if(s.direction==='receive'&&s.phase==='answering'&&v.op==='file'&&typeof v.name==='string'&&Number.isSafeInteger(v.size)&&v.size>=0){s.name=filename(v.name);s.total=v.size;s.phase='save';this.status(`${s.name} · ${bytes(s.total)} · ${route(s.mode)}`);this.draw();return}
  if(s.direction==='send'&&s.phase==='meta'&&v.op==='ready'){s.phase='sending';s.total=s.file.size;clearTimeout(s.timer);this.progress(s);this.pump(s).catch(e=>this.fail(e,s));return}
  if(s.direction==='send'&&['sending','finishing'].includes(s.phase)&&v.op==='ack'&&Number.isSafeInteger(v.offset)&&v.offset>s.ack&&v.offset<=s.offset){s.ack=v.offset;this.progress(s);this.pump(s).catch(e=>this.fail(e,s));return}
  if(s.direction==='receive'&&s.phase==='receiving'&&v.op==='end'&&s.offset===s.total){await s.writer.close();s.writer=null;if(this.active!==s)return;s.phase='completed';clearTimeout(s.timer);this.status('已保存 '+s.name+' · '+bytes(s.total));try{dc.send(JSON.stringify({op:'done'}))}catch{this.stop('',false)}return}
  if(s.direction==='send'&&s.phase==='finishing'&&s.ack===s.total&&v.op==='done'){this.stop('对方已保存 '+s.file.name+' · '+bytes(s.total),true);return}
  throw Error('文件协议或接收状态不符');
 }
 async save(s){if(this.active!==s||s?.phase!=='save')return;s.phase='picking';this.draw();const handle=await window.showSaveFilePicker({suggestedName:s.name});if(this.active!==s)return;const writer=await handle.createWritable();if(this.active!==s){await writer.abort();return}s.writer=writer;s.phase='receiving';clearTimeout(s.timer);s.dc.send(JSON.stringify({op:'ready'}));this.progress(s)}
 route(s){return s.path||route(s.mode)}
 async path(s){try{const pair=pickSelectedPair(await s.pc.getStats());if(this.active!==s)return;const label=pathLabel(pair);if(!label)return;s.path=label;if(s.kind==='screen'&&s.phase!=='picking'){this.status((s.direction==='send'?'正在共享屏幕':'正在观看屏幕')+' · '+label)}else if(s.kind==='file'&&['receiving','sending','finishing'].includes(s.phase)){this.progress(s)}}catch{}}
 progress(s){const at=s.direction==='send'?s.ack:s.offset;this.status(`${s.direction==='send'?'发送':'接收'} ${bytes(at)} / ${bytes(s.total)} · ${this.route(s)}`);clearTimeout(s.timer);s.timer=setTimeout(()=>{if(this.active===s)this.stop('传输长时间无进展，已取消',true)},90_000)}
 async pump(s){if(this.active!==s||s.phase!=='sending'||s.pumping)return;s.pumping=true;try{
  while(this.active===s&&s.offset<s.total&&s.offset-s.ack<WINDOW&&s.dc.bufferedAmount<WINDOW){const end=Math.min(s.offset+CHUNK,s.total,s.ack+WINDOW),part=await s.file.slice(s.offset,end).arrayBuffer();if(this.active!==s)return;s.dc.send(part);s.offset=end}
  if(this.active===s&&s.offset===s.total){s.phase='finishing';s.dc.send(JSON.stringify({op:'end'}))}
 }finally{s.pumping=false}}
 fail(e,s=this.active){if(s!==this.active)return;this.stop(e.name==='AbortError'||e.name==='NotAllowedError'?'已取消或未授予权限':e.message,true)}
 stop(message,notify){const s=this.active;this.active=null;if(s){if(notify)try{this.signal(s,'end')}catch{}clearTimeout(s.timer);clearTimeout(s.drop);s.stream?.getTracks().forEach(t=>t.stop());s.dc?.close();s.pc?.close();s.writer?.abort().catch(()=>{});if(s.phase!=='completed')this.status(message);this.draw()}
  el('liveCapture').hidden=true;const v=el('liveVideo');v.srcObject=null;v.hidden=true;
  if(!s&&message)this.status(message);
 }
}
