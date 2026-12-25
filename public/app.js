import {LiveTools} from './live.js';
import {identityLabel} from './identity.js';
import {CallUI} from './call.js';
const $=id=>document.getElementById(id);
let self,room=new URL(location.href).searchParams.get('room')||localStorage.getItem('chat-room')||'lobby';if(!/^[a-zA-Z0-9-]{1,80}$/.test(room))room='lobby';
let ws,reconnect,heartbeat,next=null,connected=false,selected=null,roomGeneration=0,messages=new Map(),uploadTask=null,rec=null,recStream=null,chunks=[],recordBlob=null,recordStarted=0,recordTimer;
export function notice(s){$('notice').textContent=s}
export async function api(path,options={}){const res=await fetch(path,{...options,headers:{...(options.body?{'Content-Type':'application/json'}:{}),...options.headers}});let b;try{b=await res.json()}catch{throw new Error('服务器响应格式异常')}if(!res.ok){const e=new Error(b.error||'请求失败');e.status=res.status;if(b.diagnostics){e.diagnostics=b.diagnostics;console.error('SFU 诊断信息',b.diagnostics)}throw e}return b}
const endpoint=(op,arg='')=>`/api/r/${room}/${op}${arg?'/'+encodeURIComponent(arg):''}`;
export const post=(op,b={},headers={})=>api(endpoint(op),{method:'POST',headers,body:JSON.stringify(b)});
const call=new CallUI({post,notice,connected:()=>connected,self:()=>self,room:()=>room});
const live=new LiveTools({post,send:v=>{if(ws?.readyState!==1)throw Error('房间连接未建立');ws.send(JSON.stringify(v))}});

// 输入中提示只走 WebSocket 广播，不写入 D1；每条连接至少间隔 2 秒才发一次。
const typingPeers=new Map();let typingSentAt=0;
function sendTyping(){if(!connected||ws?.readyState!==1||!$('messageText').value.trim())return;const t=Date.now();if(t-typingSentAt<2000)return;typingSentAt=t;try{ws.send(JSON.stringify({type:'typing'}))}catch{}}
function renderTyping(){const el=$('typing');if(!el)return;const labels=[...typingPeers.values()].map(v=>v.label);if(!labels.length){el.hidden=true;el.textContent='';return}el.hidden=false;el.textContent=labels.length===1?labels[0]+' 正在输入…':labels.slice(0,2).join('、')+(labels.length>2?` 等 ${labels.length} 人`:'')+' 正在输入…'}
function showTyping(v){if(!v||typeof v.id!=='string'||v.id===self?.id)return;const prev=typingPeers.get(v.id);if(prev)clearTimeout(prev.timer);typingPeers.set(v.id,{label:identityLabel(v.nickname,v.id),timer:setTimeout(()=>{typingPeers.delete(v.id);renderTyping()},4000)});renderTyping()}
function clearTyping(id){const entry=typingPeers.get(id);if(!entry)return;clearTimeout(entry.timer);typingPeers.delete(id);renderTyping()}
function resetTyping(){for(const entry of typingPeers.values())clearTimeout(entry.timer);typingPeers.clear();typingSentAt=0;renderTyping()}
const clock=new Intl.DateTimeFormat('zh-CN',{hour:'2-digit',minute:'2-digit',hour12:false});
const time=v=>clock.format(v);
const size=v=>v>=1024**2?(v/1024**2).toFixed(1)+' MB':Math.ceil(v/1024)+' KB';
function bottom(){const e=$('messages');e.scrollTop=e.scrollHeight;$('unread').hidden=true}
function nearBottom(){const e=$('messages');return e.scrollHeight-e.scrollTop-e.clientHeight<100}
function identity(){ $('identity').textContent=identityLabel(self.nickname,self.id)+' · 匿名会话';$('nickname').value=self.nickname }
function newEl(tag,cls,value){const e=document.createElement(tag);if(cls)e.className=cls;if(value!==undefined)e.textContent=value;return e}
async function mediaURL(m){const rid=room;return (await api(`/api/r/${rid}/download/${m.id}`)).url}
const avatarColors=['#C66A3A','#4E8C8A','#7C6BB0','#C99A3E','#5A9E6F','#B5546A'];
function avatarColor(name){let h=2166136261;for(const ch of name)h=Math.imul(h^ch.codePointAt(0),16777619);return avatarColors[(h>>>0)%avatarColors.length]}
function localDay(value){const d=new Date(value);return `${d.getFullYear()}-${d.getMonth()}-${d.getDate()}`}
function dayLabel(value){const d=new Date(value),today=new Date(),yesterday=new Date();yesterday.setDate(today.getDate()-1);if(localDay(d)===localDay(today))return '今天';if(localDay(d)===localDay(yesterday))return '昨天';return new Intl.DateTimeFormat('zh-CN',{year:d.getFullYear()===today.getFullYear()?undefined:'numeric',month:'long',day:'numeric'}).format(d)}
function messageKey(m){return JSON.stringify([m.id,m.authorId,m.nickname,m.created,m.kind,m.deleted,m.text,m.filename,m.size,m.duration,m.mine])}
// Reference artwork is locally bundled; Unicode text remains the wire format for older clients.
const referenceEmoji=new Map([["😀","000.png"],["🥺","001.png"],["😍","002.png"],["😠","003.png"],["😎","004.png"],["😭","005.png"],["😊","006.png"],["🤐","007.png"],["😴","008.png"],["😣","009.png"],["🥵","010.png"],["😡","011.png"],["😜","012.png"],["😁","013.png"],["😲","014.png"],["☹️","015.png"],["😟","016.png"],["🤣","017.png"],["🥹","018.png"],["🤭","019.png"],["☺️","020.png"],["😯","021.png"],["😕","022.png"],["😑","023.png"],["😰","024.png"],["😄","025.png"],["❓","026.png"],["🤫","027.png"],["😵","028.png"],["😢","029.png"],["💀","030.png"],["🤯","031.png"],["🫢","032.png"],["😓","033.png"],["😮‍💨","034.png"],["🙏","035.png"],["😬","036.png"],["😚","037.png"],["🤗","038.png"],["😔","039.png"],["😞","040.png"],["😏","041.png"],["😘","042.png"],["😆","043.png"],["😷","044.png"],["😳","045.png"],["😂","046.png"],["😱","047.png"],["😌","048.png"],["😒","049.png"],["🙋","050.png"],["🙈","051.png"],["😋","052.png"],["😈","053.png"],["🫣","054.png"],["🫠","055.png"],["💋","056.png"],["❤️","057.png"],["💔","058.png"],["🧍","059.png"],["👍","060.png"],["👎","061.png"],["🤝","062.png"],["✌️","063.png"],["🤞","064.png"],["🤙","065.png"],["✊","066.png"],["👌","067.png"],["🍺","068.png"],["☕","069.png"],["🎂","070.png"],["🌹","071.png"],["🥀","072.png"],["🔪","073.png"],["💣","074.png"],["💩","075.png"],["🌙","076.png"],["🌞","077.png"],["🎉","078.png"],["🎁","079.png"],["🧧","080.png"],["🀅","081.png"],["🧨","082.png"],["🎆","083.png"],["🧯","084.png"],["🐷","085.png"],["🐧","086.png"]]);
const segmenter=typeof Intl.Segmenter==='function'?new Intl.Segmenter(undefined,{granularity:'grapheme'}):null;
function renderTextWithEmoji(node,text){const pieces=segmenter?segmenter.segment(text):text;let plain='';const flush=()=>{if(plain){node.append(document.createTextNode(plain));plain=''}};for(const piece of pieces){const part=segmenter?piece.segment:piece;const asset=referenceEmoji.get(part);if(asset){flush();const img=document.createElement('img');img.className='inline-emoji';img.src='/emoji-ref/'+asset;img.alt=part;img.draggable=false;node.append(img)}else plain+=part}flush()}
function messageLabel(m){return identityLabel(m.nickname,m.authorId)}
// Tickets live for only a minute. Request them near the viewport, not for every
// attachment on every history page. One observer serves the entire message list.
const previews=new WeakMap();
const previewObserver=window.IntersectionObserver&&new IntersectionObserver(entries=>{
  for(const {target,isIntersecting} of entries){
    if(!isIntersecting)continue;
    previewObserver.unobserve(target);
    if(target.isConnected)previews.get(target)?.();
    previews.delete(target);
  }
},{root:$('messages'),rootMargin:'400px 0px'});
function preparePreview(article,el,m){
  async function load(){
    const saved=el.currentTime||0;
    try{
      const url=await mediaURL(m);
      if(!article.isConnected)return;
      if(saved)el.addEventListener('loadedmetadata',()=>{el.currentTime=saved},{once:true});
      el.src=url;
    }catch(error){if(article.isConnected)notice(error.message)}
  }
  let lastRetry=0;
  el.onerror=()=>{
    if(!article.isConnected||Date.now()-lastRetry<30000)return;
    lastRetry=Date.now();load();
  };
  if(previewObserver){previews.set(article,load);previewObserver.observe(article)}else load();
}
async function openMedia(article,m){
  try{
    const src=await mediaURL(m);
    if(!article.isConnected)return;
    const video=m.kind==='video';
    $('fullVideo').hidden=!video;$('fullImage').hidden=video;
    $(video?'fullVideo':'fullImage').src=src;$('lightbox').showModal();
  }catch(error){if(article.isConnected)notice(error.message)}
}
function renderMessage(m){const label=messageLabel(m);const e=newEl('article','message'+(m.mine?' mine':''));e.dataset.id=m.id;const avatar=newEl('span','message-avatar',Array.from((m.nickname||'?').trim())[0]||'?');avatar.style.backgroundColor=avatarColor(m.authorId||m.nickname||'?');avatar.setAttribute('aria-hidden','true');avatar.title=label;const content=newEl('div','message-content'),meta=newEl('div','meta');meta.append(newEl('span','nickname',label),newEl('time','',time(m.created)));content.append(meta);const bubble=newEl('div','bubble'+(m.deleted?' deleted':''));if(m.deleted)bubble.textContent='消息已删除';else if(m.kind==='text')renderTextWithEmoji(bubble,m.text||'');else if(m.kind==='file'){const card=newEl('div','file-card'),icon=newEl('span','file-icon','▤'),info=newEl('div','file-info'),a=newEl('a','',m.filename||'文件');a.href='#';a.onclick=async ev=>{ev.preventDefault();try{const link=document.createElement('a');link.href=await mediaURL(m);if(!e.isConnected)return;link.download=m.filename||'download';link.click()}catch(e){notice(e.message)}};info.append(a,newEl('small','',size(m.size)));card.append(icon,info);bubble.append(card)}else{let el;if(m.kind==='audio'){const card=newEl('div','audio-card');card.append(newEl('span','audio-symbol','♫'));el=document.createElement('audio');el.controls=true;el.preload='metadata';card.append(el);bubble.append(card)}else{el=document.createElement(m.kind==='image'?'img':'video');if(m.kind==='image'){el.className='media-image';el.alt=m.filename||'聊天图片';el.loading='lazy';el.setAttribute('role','button');el.tabIndex=0;el.setAttribute('aria-label',`查看原图：${m.filename||'聊天图片'}`);const openImage=()=>openMedia(e,m);el.onclick=openImage;el.onkeydown=ev=>{if(ev.key==='Enter'||ev.key===' '){ev.preventDefault();openImage()}}}else{
  el.className='media-video';el.controls=true;el.preload='metadata';el.playsInline=true}}
  preparePreview(e,el,m);
  if(m.kind==='audio')bubble.querySelector('.audio-card').append(newEl('small','',`${m.duration?Math.round(m.duration)+' 秒 · ':''}${size(m.size)}`));else{if(m.kind==='video'){const large=newEl('button','enlarge','放大视频');large.type='button';large.onclick=()=>openMedia(e,m);bubble.append(large)}bubble.append(el,newEl('small','',`${m.filename||''}${m.size?' · '+size(m.size):''}${m.duration?' · '+Math.round(m.duration)+' 秒':''}`))}}content.append(bubble,newEl('time','message-time',time(m.created)));e.append(avatar,content);if(!m.deleted){bubble.tabIndex=0;bubble.setAttribute('aria-haspopup','menu');bubble.setAttribute('aria-label',`${label}：${m.text||m.filename||'媒体消息'}。长按或按菜单键打开操作`);let press;const stop=()=>clearTimeout(press);bubble.addEventListener('pointerdown',ev=>{if(ev.button!==0)return;press=setTimeout(()=>{if(e.isConnected)openMessageMenu(m,bubble)},500)});for(const event of ['pointerup','pointercancel','pointermove','pointerleave'])bubble.addEventListener(event,stop);bubble.oncontextmenu=ev=>{ev.preventDefault();stop();openMessageMenu(m,bubble)};bubble.onkeydown=ev=>{if(ev.key==='ContextMenu'||ev.key==='F10'&&ev.shiftKey){ev.preventDefault();openMessageMenu(m,bubble)}}}return e}
const renderedMessages=new Map(),renderedDividers=new Map(),announcedMessages=new Set();let renderedOrder=[];
function orderedMessages(){return [...messages.values()].sort((a,b)=>a.created-b.created||(a.id<b.id?-1:a.id>b.id?1:0))}
function sameGroup(a,b){return !!a&&!!b&&!!a.authorId&&a.authorId===b.authorId&&a.mine===b.mine&&a.nickname===b.nickname&&localDay(a.created)===localDay(b.created)&&Math.abs(a.created-b.created)<300000}
function applyMessageClass(node,m,prev,next){node.className='message'+(m.mine?' mine':'');if(sameGroup(prev,m))node.classList.add('grouped');if(!sameGroup(m,next))node.classList.add('group-end')}
function refreshGroupAt(index){for(let i=Math.max(0,index-1);i<=Math.min(renderedOrder.length-1,index+1);i++){const m=messages.get(renderedOrder[i]),node=renderedMessages.get(m.id)?.node;if(node)applyMessageClass(node,m,messages.get(renderedOrder[i-1]),messages.get(renderedOrder[i+1]))}}
function renderMessages(){const list=$('messageList'),items=orderedMessages(),desired=[],live=new Set(),days=new Set();let prev=null;for(const [itemIndex,m] of items.entries()){const day=localDay(m.created);if(!days.has(day)){let divider=renderedDividers.get(day);if(!divider){divider=newEl('div','date-divider',dayLabel(m.created));divider.dataset.day=day;renderedDividers.set(day,divider)}desired.push(divider);days.add(day)}let cached=renderedMessages.get(m.id),key=messageKey(m),node=cached?.key===key?cached.node:renderMessage(m);if(cached&&node!==cached.node&&cached.node.isConnected)cached.node.replaceWith(node);applyMessageClass(node,m,prev,items[itemIndex+1]);renderedMessages.set(m.id,{key,node});desired.push(node);live.add(m.id);prev=m}for(let i=0;i<desired.length;i++){const current=list.children[i];if(current!==desired[i])list.insertBefore(desired[i],current||null)}while(list.children.length>desired.length)list.lastElementChild.remove();for(const id of renderedMessages.keys())if(!live.has(id))renderedMessages.delete(id);for(const day of renderedDividers.keys())if(!days.has(day))renderedDividers.delete(day);renderedOrder=items.map(m=>m.id);$('empty').hidden=items.length>0}
function announceMessage(m){if(!m||m.deleted||announcedMessages.has(m.id))return;announcedMessages.add(m.id);if(announcedMessages.size>500)announcedMessages.delete(announcedMessages.values().next().value);const kind={image:'图片',video:'视频',audio:'语音',file:'文件'}[m.kind];$('messageAnnouncements').textContent=m.kind==='text'?`新消息，${messageLabel(m)}：${m.text}`:`${messageLabel(m)}发送了${kind||'消息'}`}
// Only a complete history snapshot may advance the pagination cursor. A live
// deletion is final, even if an earlier GET or send acknowledgement arrives late.
let loaded=false,olderRequest=null,syncRequest=null,entryRequest=null;
let attempts=0,openTimer,syncRetry;
const drafts=new Map(),pendingDeletes=new Set();
function mergeMessage(m){
  if(messages.get(m.id)?.deleted&&!m.deleted)return null;
  if(pendingDeletes.delete(m.id)||m.deleted){
    const article=renderedMessages.get(m.id)?.node;
    if(article)previewObserver?.unobserve(article);
    m={...m,deleted:1,text:null,filename:null,mime:null,duration:null,size:null};
    if(replying?.id===m.id)clearReply();
    if(menuMessage?.id===m.id)closeMessageMenu();
  }
  messages.set(m.id,m);
  return m
}
function putMessage(value,{announce=false}={}){
  const cached=renderedMessages.get(value.id),key=messageKey(value);
  if(cached?.key===key)return;
  const stick=nearBottom(),m=mergeMessage(value);
  if(!m)return;
  const last=messages.get(renderedOrder.at(-1));
  if(cached){
    const node=renderMessage(m);
    cached.node.replaceWith(node);
    renderedMessages.set(m.id,{key:messageKey(m),node});
    refreshGroupAt(renderedOrder.indexOf(m.id));
  }else if(!last||last.created<m.created||(last.created===m.created&&last.id<m.id)){
    const list=$('messageList'),node=renderMessage(m),day=localDay(m.created);
    if(!last||localDay(last.created)!==day){
      const divider=newEl('div','date-divider',dayLabel(m.created));
      divider.dataset.day=day;renderedDividers.set(day,divider);list.append(divider);
    }
    list.append(node);renderedMessages.set(m.id,{key:messageKey(m),node});
    renderedOrder.push(m.id);refreshGroupAt(renderedOrder.length-1);
  }else renderMessages();
  $('empty').hidden=true;
  if(stick)bottom();else if(!cached)$('unread').hidden=false;
  if(announce&&!cached)announceMessage(m)
}
async function loadPage(cursor,task){
  const timeout=setTimeout(()=>task.abort(),15000);
  try{return await api(endpoint('history')+(cursor?'?before='+encodeURIComponent(cursor):''),{signal:task.signal})}
  finally{clearTimeout(timeout)}
}
function history(){
  if(olderRequest)return olderRequest.promise;
  if(!next)return Promise.resolve(false);
  const task=olderRequest=new AbortController();
  $('older').disabled=true;
  task.promise=loadPage(next,task).then(page=>{
    if(task!==olderRequest)return false;
    const scroller=$('messages'),offset=scroller.scrollHeight-scroller.scrollTop;
    for(const m of page.messages)mergeMessage(m);
    next=page.next;renderMessages();$('older').hidden=!next;
    scroller.scrollTop=scroller.scrollHeight-offset;
    return true
  }).catch(e=>{if(task===olderRequest)handleAuth(e);return false}).finally(()=>{
    if(task===olderRequest){olderRequest=null;$('older').disabled=false;if(!syncRequest)pendingDeletes.clear()}
  });
  return task.promise
}
async function resync(){
  clearTimeout(syncRetry);syncRequest?.abort();
  const task=syncRequest=new AbortController(),oldest=loaded&&renderedOrder[0],batch=[];
  let cursor=null;
  try{
    do{
      const page=await loadPage(cursor,task);
      if(task!==syncRequest)return;
      // Keep only new or changed rows while checking older pages for missed deletions.
      for(const m of page.messages){if(renderedMessages.get(m.id)?.key!==messageKey(m))batch.push(m)}
      cursor=page.next;
      if(!oldest||page.messages.some(m=>m.id===oldest))break;
    }while(cursor);
    const stick=!loaded||nearBottom(),top=$('messages').scrollTop;
    if(!oldest)next=cursor;
    let hasNew=false;
    for(const m of batch){if(!messages.has(m.id))hasNew=true;mergeMessage(m)}
    if(batch.length)renderMessages();
    loaded=true;$('older').hidden=!next;
    if(stick)bottom();else{$('messages').scrollTop=top;if(hasNew)$('unread').hidden=false}
  }catch(e){
    if(task!==syncRequest)return;
    handleAuth(e);
    if(connected&&(!e.status||e.status>=500||e.status===429))syncRetry=setTimeout(resync,5000);
  }finally{if(task===syncRequest){syncRequest=null;if(!olderRequest)pendingDeletes.clear()}}
}
function handleAuth(e){
  notice(e.message);
  if(e.status===403){disconnect();openPrivate(false)}
  if(e.status===401){disconnect();if(!$('entry').open)$('entry').showModal()}
}
function status(kind,label){$('connection').className='connection '+kind;$('connection').textContent=label}
function disconnect(){
  connected=false;clearTimeout(reconnect);clearInterval(heartbeat);clearTimeout(openTimer);clearTimeout(syncRetry);
  entryRequest?.abort();syncRequest?.abort();olderRequest?.abort();
  entryRequest=syncRequest=olderRequest=null;pendingDeletes.clear();$('older').disabled=false;
  if(ws){const old=ws;ws=null;old.close()}
  live.reset();resetTyping();selected=null;$('members').replaceChildren();$('count').textContent='在线人数未知';
  status('disconnected','已断开连接')
}
function showOffline(){disconnect();status('disconnected','网络已离线，等待恢复…')}
window.addEventListener('offline',showOffline);
function retryConnection(){
  if(navigator.onLine===false){showOffline();return}
  clearTimeout(reconnect);
  const delay=Math.min(30000,1500*2**Math.min(attempts++,5))*(0.8+Math.random()*0.2);
  status('disconnected',`连接中断，${Math.ceil(delay/1000)} 秒后重试…`);
  reconnect=setTimeout(enter,delay)
}
function onSocketEvent(v){
  if(v.type==='message'){clearTyping(v.message?.authorId);putMessage(v.message,{announce:true})}
  if(v.type==='typing')showTyping(v);
  if(v.type==='deleted'){
    const m=messages.get(v.id);
    if(m)putMessage({...m,deleted:1,text:null});
    else if(syncRequest||olderRequest)pendingDeletes.add(v.id);
  }
  if(v.type==='ready'&&v.livePeer)live.ready(v);
  if(v.type==='live'){const active=live.active;live.event(v).catch(e=>live.fail(e,active||live.active))}
  if(v.type==='presence'){
    live.presence(v.livePeers,self?.id);renderMembers(v.members);
    for(const id of typingPeers.keys())if(!v.members.some(m=>m.id===id))clearTyping(id);
    $('count').textContent=v.count+' 人在线';
  }
  if(v.type==='call-changed')call.refresh().catch(e=>notice(e.message))
}
function connect(){
  const url=new URL(endpoint('ws'),location.href);
  url.protocol=location.protocol==='https:'?'wss:':'ws:';
  const socket=ws=new WebSocket(url);
  let awaitingPong=false;
  function lost(){
    if(ws!==socket)return;
    disconnect();retryConnection();
    // HTTP history is still useful on networks that block WebSocket upgrades.
    if(!loaded&&navigator.onLine!==false)resync();
  }
  openTimer=setTimeout(lost,12000);
  socket.onopen=()=>{
    if(ws!==socket)return;
    clearTimeout(openTimer);connected=true;status('connected','实时连接已建立');
    // Fetch after the upgrade so nothing can fall between the snapshot and live events.
    resync();
    heartbeat=setInterval(()=>{
      if(ws!==socket)return;
      if(awaitingPong||socket.readyState!==1){lost();return}
      try{socket.send('ping');awaitingPong=true}catch{lost()}
    },25000)
  };
  socket.onmessage=ev=>{
    if(ws!==socket)return;
    let v;try{v=JSON.parse(ev.data)}catch{return}
    if(v?.type==='pong'){awaitingPong=false;attempts=0;return}
    if(v?.type)onSocketEvent(v)
  };
  socket.onclose=lost;
  socket.onerror=()=>{if(ws===socket)status('disconnected','网络连接失败，等待重试…')}
}
function renderMembers(members){$('members').replaceChildren();for(const m of members){const b=newEl('button',selected===m.id?'selected':'',identityLabel(m.nickname,m.id)+(m.id===self.id?'（我）':''));b.title=m.id===self.id?'当前匿名会话':'选择此人发起一对一通话';b.disabled=m.id===self.id;b.onclick=()=>{selected=selected===m.id?null:m.id;renderMembers(members);notice(selected?'已选中 '+identityLabel(m.nickname,m.id)+'，语音/视频按钮将发起一对一通话':'已取消选择，语音/视频按钮将发起多人通话')};$('members').append(b)}if(!members.some(m=>m.id===selected))selected=null}
async function enter(){
  disconnect();
  if(navigator.onLine===false){showOffline();return}
  const task=entryRequest=new AbortController();
  status('connecting','正在连接…');
  const timeout=setTimeout(()=>task.abort(),15000);
  try{
    const b=await api(endpoint('state'),{signal:task.signal});
    if(entryRequest!==task)return;
    $('roomName').textContent=b.room.name;$('roomCode').hidden=b.room.kind!=='private';
    $('lobby').classList.toggle('is-current',room==='lobby');
    $('roomCode').textContent='房号 '+room;$('roomCode').setAttribute('aria-label','房号 '+room+'，点击复制');
    localStorage.setItem('chat-room',room);
    const url=new URL(location.href);url.searchParams.set('room',room);window.history.replaceState({},'',url);
    notice('');connect();call.refresh(b).catch(e=>notice(e.message));
  }catch(e){
    if(entryRequest!==task)return;
    if(!e.status||e.status>=500||e.status===429)retryConnection();
    else{status('disconnected','未进入房间');handleAuth(e)}
  }finally{clearTimeout(timeout);if(entryRequest===task)entryRequest=null}
}
let switching=false;
async function switchRoom(rid){
  if(switching)return;
  if(call.busy){notice('正在协商通话，请等待设备准备完成或失败后再切换房间');return}
  switching=true;
  try{
    await call.leave();cancelUpload();cancelRecording();clearReply();closeMessageMenu();
    if($('searchDialog').open)$('searchDialog').close();
    if($('lightbox').open)$('lightbox').close();
    const input=$('messageText');
    if(input.value)drafts.set(room,input.value);else drafts.delete(room);
    disconnect();roomGeneration++;room=rid;attempts=0;loaded=false;next=null;
    previewObserver?.disconnect();
    messages.clear();renderedMessages.clear();renderedDividers.clear();announcedMessages.clear();renderedOrder=[];
    $('messageList').replaceChildren();$('pending').replaceChildren();$('messageAnnouncements').textContent='';
    $('empty').hidden=false;$('older').hidden=true;$('unread').hidden=true;$('roomCode').hidden=true;
    $('roomName').textContent=rid==='lobby'?'公共大厅':'私人房间';
    $('searchInput').value='';$('searchResults').replaceChildren();
    $('replyText').textContent='';$('replyName').textContent='';deleting=null;
    input.value=drafts.get(room)||'';input.oninput();
  }finally{switching=false}
  await enter()
}
let privateCreate=true;function openPrivate(create){privateCreate=create;$('privateTitle').textContent=create?'创建私人房间':'输入私人房间口令';$('roomLabel').hidden=!create;$('roomInput').required=create;$('password').value='';$('privateError').textContent='';if(!$('private').open)$('private').showModal()}
const searchKind={image:'图片',video:'视频',audio:'语音',file:'文件'};
function renderHighlight(node,value,query){const lower=value.toLowerCase(),needle=query.toLowerCase();let at=0,index;while(needle&&(index=lower.indexOf(needle,at))>=0){if(index>at)node.append(document.createTextNode(value.slice(at,index)));node.append(newEl('mark','',value.slice(index,index+needle.length)));at=index+needle.length}if(at<value.length)node.append(document.createTextNode(value.slice(at)))}
function renderSearchResults(results,query){const box=$('searchResults');box.replaceChildren();$('searchEmpty').hidden=results.length>0;for(const r of results){const item=newEl('button','search-result');item.type='button';const meta=newEl('div','search-result-meta');meta.append(newEl('span','search-result-name',identityLabel(r.nickname,r.authorId)),newEl('time','',time(r.created)));if(r.kind!=='text')meta.append(newEl('span','search-result-kind',searchKind[r.kind]||'媒体'));const body=newEl('p','search-result-text');renderHighlight(body,r.snippet||'',query);item.append(meta,body);item.onclick=()=>{ $('searchDialog').close();jumpToMessage(r.id).catch(e=>notice(e.message)) };box.append(item)}}
function openSearch(){if(!$('searchDialog').open){$('searchResults').replaceChildren();$('searchEmpty').hidden=true;$('searchError').textContent='';$('searchDialog').showModal()}$('searchInput').focus();$('searchInput').select()}
async function jumpToMessage(id){const gen=roomGeneration;if(!messages.has(id)){let pages=0;while(next&&pages++<12){if(!await history()||gen!==roomGeneration)return;if(messages.has(id))break}}const node=renderedMessages.get(id)?.node;if(!node){notice('这条消息不在可加载的历史范围内');return}node.scrollIntoView({block:'center',behavior:matchMedia('(prefers-reduced-motion: reduce)').matches?'instant':'smooth'});node.classList.add('is-target');setTimeout(()=>node.classList.remove('is-target'),2400)}
$('searchMenu').onclick=()=>{$('roomMore').hidden=true;$('moreToggle').setAttribute('aria-expanded','false');openSearch()};
$('searchClose').onclick=()=>$('searchDialog').close();
$('searchForm').onsubmit=async ev=>{ev.preventDefault();const query=$('searchInput').value.trim();if(!query)return;const gen=roomGeneration,button=ev.submitter;if(button)button.disabled=true;try{const b=await api(endpoint('search')+'?q='+encodeURIComponent(query));if(gen!==roomGeneration)return;$('searchError').textContent='';renderSearchResults(b.results||[],query)}catch(e){if(gen===roomGeneration)$('searchError').textContent=e.message}finally{if(button)button.disabled=false}};
function closeDrawer(){
  document.body.classList.remove('drawer-open');
  $('menuToggle').setAttribute('aria-expanded','false');$('menuToggle').setAttribute('aria-label','打开导航菜单');
}
$('count').onclick=()=>{const bar=document.querySelector('.memberbar'),open=bar.classList.toggle('members-open');$('count').setAttribute('aria-expanded',String(open))};$('menuToggle').onclick=()=>{const open=document.body.classList.toggle('drawer-open');$('menuToggle').setAttribute('aria-expanded',String(open));$('menuToggle').setAttribute('aria-label',open?'关闭导航菜单':'打开导航菜单')};$('drawerBackdrop').onclick=closeDrawer;$('newRoom').onclick=()=>{closeDrawer();openPrivate(true)};$('lobby').onclick=()=>{closeDrawer();switchRoom('lobby')};$('privateCancel').onclick=()=>{$('private').close();if(!privateCreate)switchRoom('lobby')};$('privateForm').onsubmit=async ev=>{ev.preventDefault();const button=ev.submitter;button.disabled=true;try{if(privateCreate){const r=await api('/api/rooms',{method:'POST',body:JSON.stringify({name:$('roomInput').value,password:$('password').value})});$('private').close();await switchRoom(r.id)}else{await post('join',{password:$('password').value});$('private').close();await enter()}}catch(e){$('privateError').textContent=e.message}finally{button.disabled=false}};
$('rename').onclick=()=>{closeDrawer();$('entry').showModal()};$('entryForm').onsubmit=async ev=>{ev.preventDefault();ev.submitter.disabled=true;try{self=await api('/api/session',{method:'POST',body:JSON.stringify({nickname:$('nickname').value})});localStorage.setItem('chat-nickname',self.nickname);identity();$('entry').close();await enter()}catch(e){$('entryError').textContent=e.message}finally{ev.submitter.disabled=false}};
$('share').onclick=async()=>{$('roomMore').hidden=true;$('moreToggle').setAttribute('aria-expanded','false');try{await navigator.clipboard.writeText(location.href);notice('房间链接已复制。私人房间仍需口令。')}catch{notice('复制失败，请复制地址栏中的链接')}};
$('older').onclick=()=>history();$('messages').onscroll=()=>{if(nearBottom())$('unread').hidden=true;if($('messages').scrollTop<30&&next)history()};$('unread').onclick=bottom;$('closeLightbox').onclick=()=>{$('lightbox').close();$('fullImage').removeAttribute('src')};
$('composer').onsubmit=ev=>{ev.preventDefault();const typed=$('messageText').value.trim();if(!typed)return;const value=replying?`回复 ${messageLabel(replying)}：${(replying.text||replying.filename||'媒体消息').slice(0,160)}\n${typed}`:typed;if(value.length>4000){notice('引用和消息合计不能超过 4000 字，请缩短后发送');return}clearReply();const clientId=crypto.randomUUID(),rid=room,gen=roomGeneration,box=newEl('div','pending',value);const retry=newEl('button','','重试');retry.hidden=true;box.append(retry);$('pending').append(box);$('messageText').value='';$('messageText').style.height='44px';$('messageText').oninput();async function send(){retry.hidden=true;box.firstChild.textContent=value+' · 发送中';try{const result=await api(`/api/r/${rid}/send`,{method:'POST',body:JSON.stringify({text:value,clientId})});if(gen===roomGeneration)putMessage(result.message,{announce:true});box.remove()}catch(e){box.firstChild.textContent=value+' · '+e.message;retry.hidden=false}}retry.onclick=send;send();bottom()};$('messageText').onkeydown=ev=>{if(ev.key==='Enter'&&!ev.shiftKey&&!ev.isComposing){ev.preventDefault();$('composer').requestSubmit()}};$('messageText').oninput=()=>{$('messageText').style.height='auto';$('messageText').style.height=Math.min(156,$('messageText').scrollHeight)+'px';const hasText=!!$('messageText').value.trim();$('send').disabled=!hasText;$('send').hidden=!hasText;$('record').hidden=hasText;if(hasText)sendTyping()};
function cancelUpload(){if(uploadTask){uploadTask.cancelled=true;uploadTask.xhr?.abort();if(uploadTask.id)api(`/api/r/${uploadTask.room}/cancel-upload/${uploadTask.id}`,{method:'POST',body:'{}'}).catch(()=>{});uploadTask=null}$('uploadStatus').hidden=true}
async function upload(file,kind='file',duration=null){const mime=file.type.split(';')[0];const category=kind==='audio'?'audio':['image/png','image/jpeg','image/gif','image/webp'].includes(mime)?'image':['video/mp4','video/webm','video/ogg','video/quicktime'].includes(mime)?'video':'file';const limits=self?.limits||{image:10485760,audio:10485760,video:104857600,file:52428800};if(file.size<=0||file.size>limits[category]){notice('文件为空或超过 '+size(limits[category])+' 的限制');return}if(uploadTask){notice('请先完成或取消当前上传');return}const task={room,file,kind,duration,clientId:crypto.randomUUID(),cancelled:false,id:null,xhr:null};uploadTask=task;$('uploadStatus').hidden=false;const label=newEl('span','',file.name+' · 准备上传'),cancel=newEl('button','secondary','取消'),retry=newEl('button','','重试');retry.hidden=true;cancel.onclick=cancelUpload;$('uploadStatus').replaceChildren(label,retry,cancel);
 async function run(){retry.hidden=true;try{if(!task.id){const b=await api(`/api/r/${task.room}/upload`,{method:'POST',body:JSON.stringify({clientId:task.clientId,filename:file.name,size:file.size,mime:file.type||'application/octet-stream',kind,duration})});task.id=b.id;task.url=b.url;task.mime=b.mime}if(task.cancelled){await api(`/api/r/${task.room}/cancel-upload/${task.id}`,{method:'POST',body:'{}'});return}
 await new Promise((resolve,reject)=>{const xhr=new XMLHttpRequest();task.xhr=xhr;xhr.open('PUT',task.url);xhr.setRequestHeader('Content-Type',task.mime);xhr.upload.onprogress=e=>{label.textContent=file.name+' · '+(e.lengthComputable?Math.round(e.loaded/e.total*100)+'%':'上传中')};xhr.onload=()=>xhr.status>=200&&xhr.status<300?resolve():reject(new Error('上传失败（'+xhr.status+'），授权可能已过期'));xhr.onerror=()=>reject(new Error('上传网络失败'));xhr.onabort=()=>reject(new Error('上传已取消'));xhr.send(file)});if(task.cancelled)return;label.textContent='正在确认并保存文件…';const b=await api(`/api/r/${task.room}/confirm-upload/${task.id}`,{method:'POST',body:'{}'});if(task.cancelled)return;if(room===task.room)putMessage(b.message,{announce:true});uploadTask=null;$('uploadStatus').hidden=true;
 }catch(e){if(!task.cancelled){label.textContent=e.message+'；可重试，或取消后重新选择文件';retry.hidden=false}}}retry.onclick=run;await run()}
$('file').onchange=()=>{const f=$('file').files[0];if(f)upload(f);$('file').value=''};
let microphoneRequest=null;
function cancelRecording(){
  microphoneRequest=null;$('record').disabled=false;
  if(rec){
    rec.onstop=rec.ondataavailable=rec.onerror=null;
    if(rec.state!=='inactive')rec.stop();
  }
  recStream?.getTracks().forEach(t=>t.stop());rec=null;recStream=null;chunks=[];recordBlob=null;clearInterval(recordTimer);const p=$('recordPreview');if(p.src)URL.revokeObjectURL(p.src);p.removeAttribute('src');$('recorder').hidden=true}
$('record').onclick=async()=>{
  if(microphoneRequest||rec||recordBlob){notice('请先发送或取消当前录音');return}
  const request=microphoneRequest=Symbol();$('record').disabled=true;
  try{
    if(!navigator.mediaDevices||!window.MediaRecorder)throw new Error('此浏览器不支持录音，请使用 HTTPS 下的现代浏览器');
    const stream=await navigator.mediaDevices.getUserMedia({audio:true});
    // A permission dialog can outlive the room or page that requested it.
    if(request!==microphoneRequest){stream.getTracks().forEach(t=>t.stop());return}
    recStream=stream;
    const mime=['audio/webm;codecs=opus','audio/ogg;codecs=opus','audio/mp4'].find(m=>MediaRecorder.isTypeSupported(m));rec=new MediaRecorder(recStream,mime?{mimeType:mime}:undefined);chunks=[];let total=0;rec.ondataavailable=e=>{if(e.data.size){chunks.push(e.data);total+=e.data.size;if(total>10*1024**2){notice('录音已达到 10 MB 限制');cancelRecording()}}};rec.onerror=()=>{notice('录音设备发生错误');cancelRecording()};rec.onstop=()=>{const duration=(Date.now()-recordStarted)/1000;recordBlob=new Blob(chunks,{type:rec.mimeType});recordBlob.duration=duration;recStream.getTracks().forEach(t=>t.stop());clearInterval(recordTimer);$('recordPreview').src=URL.createObjectURL(recordBlob);$('recordPreview').hidden=false;$('stopRecord').hidden=true;$('sendRecord').hidden=false;rec=null};recordStarted=Date.now();rec.start(500);$('recorder').hidden=false;$('recordPreview').hidden=true;$('stopRecord').hidden=false;$('sendRecord').hidden=true;recordTimer=setInterval(()=>{const t=Math.floor((Date.now()-recordStarted)/1000);$('recordTime').textContent=String(Math.floor(t/60)).padStart(2,'0')+':'+String(t%60).padStart(2,'0');if(t>=7200)rec?.stop()},500)
  }catch(e){
    if(request!==microphoneRequest)return;
    notice(e.name==='NotAllowedError'?'麦克风权限被拒绝，文字聊天仍可使用':e.message);cancelRecording()
  }finally{
    if(request===microphoneRequest){microphoneRequest=null;$('record').disabled=false}
  }
};
$('stopRecord').onclick=()=>rec?.state==='recording'&&rec.stop();$('cancelRecord').onclick=cancelRecording;$('sendRecord').onclick=()=>{if(!recordBlob)return;const extension=recordBlob.type.includes('mp4')?'m4a':recordBlob.type.includes('ogg')?'ogg':'webm';const file=new File([recordBlob],'语音-'+new Date().toISOString().slice(0,19).replaceAll(':','-')+'.'+extension,{type:recordBlob.type}),duration=recordBlob.duration;cancelRecording();upload(file,'audio',duration)};
$('audioCall').onclick=()=>call.start('audio',selected);$('videoCall').onclick=()=>call.start('video',selected);
window.addEventListener('pagehide',()=>{call.unload();cancelRecording();uploadTask?.xhr?.abort();disconnect()});
function resume(){if(self&&!ws&&!entryRequest&&!$('entry').open&&!$('private').open)enter()}
window.addEventListener('online',resume);
window.addEventListener('pageshow',e=>{if(e.persisted)resume()});
let menuMessage=null,menuAnchor=null,replying=null;
function clearReply(){replying=null;$('replyDraft').hidden=true;$('messageText').maxLength=4000}
function closeMessageMenu(){const anchor=menuAnchor;$('messageMenu').hidden=true;menuMessage=null;menuAnchor=null;return anchor}
function openMessageMenu(m,anchor){menuMessage=m;menuAnchor=anchor;const menu=$('messageMenu');$('copyMessage').hidden=m.kind!=='text';$('deleteMessage').hidden=!m.mine;menu.hidden=false;const r=anchor.getBoundingClientRect(),w=menu.offsetWidth,h=menu.offsetHeight;menu.style.left=Math.max(10,Math.min(innerWidth-w-10,r.left))+'px';menu.style.top=Math.max(10,Math.min(innerHeight-h-10,r.bottom+7))+'px';menu.querySelector('button:not([hidden])').focus()}
$('copyMessage').onclick=async()=>{const text=menuMessage?.text||'';try{await navigator.clipboard.writeText(text);notice('消息已复制')}catch{notice('复制失败，请选择消息文字后复制')}closeMessageMenu()};
$('replyMessage').onclick=()=>{replying=menuMessage;$('replyName').textContent='回复 '+messageLabel(replying);$('replyText').textContent=replying.text||replying.filename||'媒体消息';$('replyDraft').hidden=false;closeMessageMenu();$('messageText').focus()};$('cancelReply').onclick=clearReply;
let deleting=null;$('deleteMessage').onclick=()=>{deleting=menuMessage;closeMessageMenu();$('deleteDialog').showModal()};$('cancelDelete').onclick=()=>$('deleteDialog').close();$('confirmDelete').onclick=async()=>{if(!deleting)return;const gen=roomGeneration,target=deleting;try{await api(endpoint('delete',target.id),{method:'POST',body:'{}'});if(gen!==roomGeneration||deleting!==target)return;putMessage({...target,deleted:1,text:null});$('deleteDialog').close();deleting=null}catch(e){notice(e.message)}};
$('messageMenu').onkeydown=ev=>{const buttons=[...$('messageMenu').querySelectorAll('button:not([hidden])')];if(['ArrowDown','ArrowUp'].includes(ev.key)){ev.preventDefault();const i=buttons.indexOf(document.activeElement);buttons[(i+(ev.key==='ArrowDown'?1:-1)+buttons.length)%buttons.length].focus()}if(ev.key==='Escape'){ev.preventDefault();closeMessageMenu()?.focus()}};
$('joinRoomMore').onclick=()=>{$('roomMore').hidden=true;$('moreToggle').setAttribute('aria-expanded','false');$('joinRoomError').textContent='';$('joinRoomCode').value='';$('joinRoomPassword').value='';$('joinRoomDialog').showModal()};$('joinRoomCancel').onclick=()=>$('joinRoomDialog').close();$('joinRoomForm').onsubmit=async ev=>{ev.preventDefault();const code=$('joinRoomCode').value.trim(),password=$('joinRoomPassword').value;if(!/^[a-zA-Z0-9-]{1,80}$/.test(code)){$('joinRoomError').textContent='请输入有效的房号';return}ev.submitter.disabled=true;try{await api(`/api/r/${encodeURIComponent(code)}/join`,{method:'POST',body:JSON.stringify({password})});$('joinRoomDialog').close();await switchRoom(code)}catch(e){$('joinRoomError').textContent=e.message}finally{ev.submitter.disabled=false}};$('roomCode').onclick=async()=>{try{await navigator.clipboard.writeText(room);notice('房号已复制')}catch{notice('复制失败，请手动选择房号')}};
$('moreToggle').onclick=()=>{const open=$('roomMore').hidden;$('roomMore').hidden=!open;$('moreToggle').setAttribute('aria-expanded',String(open))};$('createRoomMore').onclick=()=>{$('roomMore').hidden=true;$('moreToggle').setAttribute('aria-expanded','false');$('newRoom').click()};$('renameMore').onclick=()=>{$('roomMore').hidden=true;$('moreToggle').setAttribute('aria-expanded','false');$('rename').click()};
for(const [emoji,asset] of referenceEmoji){const button=newEl('button','');button.type='button';button.setAttribute('aria-label','插入表情 '+emoji);const img=document.createElement('img');img.loading='lazy';img.src='/emoji-ref/'+asset;img.alt='';img.draggable=false;button.append(img);button.onclick=()=>{const input=$('messageText');input.setRangeText(emoji,input.selectionStart,input.selectionEnd,'end');input.oninput();input.focus();$('emojiPicker').hidden=true;$('emojiToggle').setAttribute('aria-expanded','false')};$('emojiPicker').append(button)}
$('emojiToggle').onclick=()=>{const open=$('emojiPicker').hidden;$('emojiPicker').hidden=!open;$('emojiToggle').setAttribute('aria-expanded',String(open))};
document.addEventListener('pointerdown',ev=>{if(!$('messageMenu').contains(ev.target)&&!ev.target.closest('.bubble'))closeMessageMenu();if(!ev.target.closest('#roomMore,#moreToggle')){$('roomMore').hidden=true;$('moreToggle').setAttribute('aria-expanded','false')}if(!ev.target.closest('#emojiPicker,#emojiToggle')){$('emojiPicker').hidden=true;$('emojiToggle').setAttribute('aria-expanded','false')}});
document.querySelector('.fileButton').onkeydown=ev=>{if(ev.key==='Enter'||ev.key===' '){ev.preventDefault();$('file').click()}};
document.addEventListener('keydown',ev=>{if(ev.key==='Escape'){closeMessageMenu();$('roomMore').hidden=true;$('moreToggle').setAttribute('aria-expanded','false');$('emojiPicker').hidden=true;$('emojiToggle').setAttribute('aria-expanded','false');closeDrawer();document.querySelector('.memberbar').classList.remove('members-open');$('count').setAttribute('aria-expanded','false')}});
$('messageText').oninput();$('connection').className='connection connecting';(async()=>{try{self=await api('/api/session');identity();await enter()}catch(e){$('nickname').value=localStorage.getItem('chat-nickname')||'';$('entry').showModal();if(e.status!==401)notice(e.message)}})();

$('renameMobile').onclick=()=> $('rename').click();

function syncViewport(){const viewport=window.visualViewport;const root=document.documentElement;root.style.setProperty('--app-height',`${viewport?.height||window.innerHeight}px`);root.style.setProperty('--viewport-top',`${viewport?.offsetTop||0}px`);root.style.setProperty('--header-height',`${document.querySelector('.topbar').getBoundingClientRect().height}px`)}
syncViewport();window.addEventListener('resize',syncViewport);window.visualViewport?.addEventListener('resize',syncViewport);window.visualViewport?.addEventListener('scroll',syncViewport);$('lightbox').addEventListener('close',()=>{$('fullVideo').pause();$('fullVideo').removeAttribute('src');$('fullVideo').load();$('fullImage').removeAttribute('src')});
