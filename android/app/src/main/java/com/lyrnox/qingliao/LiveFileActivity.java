package com.lyrnox.qingliao;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.*;
import org.json.*;
import org.webrtc.*;

/** Dedicated, foreground-only WebRTC file transfer. No chat uploads or broad storage access. */
public final class LiveFileActivity extends Activity {
  private static final int OPEN = 1, SAVE = 2, CHUNK = 16384, WINDOW = 524288;
  private static final long IDLE = 90000, MAX_SAFE = 9007199254740991L;
  private final ScheduledExecutorService io = Executors.newSingleThreadScheduledExecutor();
  private final Map<String,String> peers = new LinkedHashMap<>();
  private ChatNet net;
  private String room, session;
  private WebSocket ws;
  private boolean ready, relayAvailable;
  private long lease, ping;
  private Transfer active;
  private volatile boolean foreground;
  private volatile boolean picker;
  private TextView status;
  private Button send, accept, save, cancel;
  private CheckBox relay;
  private String pendingPeer;
  private boolean pendingRelay;
  private static final class Transfer {
    final String peer, key;
    final boolean outgoing, relay;
    final AtomicInteger queued = new AtomicInteger();
    final AtomicBoolean overflow = new AtomicBoolean();
    String phase, name;
    long length, written, ack, drawn, last = SystemClock.elapsedRealtime();
    InputStream in;
    OutputStream out;
    Uri destination;
    PeerConnectionFactory factory;
    PeerConnection pc;
    DataChannel dc;
    boolean gathered;
    Transfer(String peer, String key, boolean outgoing, boolean relay, String phase) {
      this.peer=peer; this.key=key; this.outgoing=outgoing; this.relay=relay; this.phase=phase;
    }
  }
  @Override public void onCreate(Bundle state) {
    super.onCreate(state);
    room=getIntent().getStringExtra("room"); session=getIntent().getStringExtra("session");
    if(room==null||!room.matches("[A-Za-z0-9-]{1,80}")||session==null){finish();return;}
    net=new ChatNet(this);
    LinearLayout layout=new LinearLayout(this); layout.setOrientation(LinearLayout.VERTICAL);
    int pad=(int)(20*getResources().getDisplayMetrics().density);layout.setPadding(pad,pad,pad,pad);
    TextView title=new TextView(this);title.setTextSize(24);title.setText("大文件直传");layout.addView(title);
    status=new TextView(this);status.setText("正在连接房间…");status.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE); layout.addView(status);
    relay=new CheckBox(this);relay.setText("使用服务器中继（仅转发加密流量）");relay.setEnabled(false);layout.addView(relay);
    send=button(layout,"选择接收者与文件",()->choosePeer(relay.isChecked()));
    accept=button(layout,"接受邀请",()->worker(()->{Transfer s=active;if(s==null||!s.phase.equals("invite"))return;s.phase="awaitOffer";signal(s,"accept",null);show("正在建立连接…");}));
    save=button(layout,"选择保存位置",()->worker(()->{Transfer s=active;if(s==null||!s.phase.equals("save"))return;s.phase="picking";show("等待选择保存位置…");runOnUiThread(()->{
      if(!foreground||isFinishing())return;
      Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,s.name); launch(i,SAVE);
    });}));
    cancel=button(layout,"拒绝或取消",()->worker(()->end("已取消",true)));
    setContentView(layout);show("正在连接房间…");
    io.scheduleWithFixedDelay(()->guard(this::tick),100,100,TimeUnit.MILLISECONDS);
  }
  private Button button(LinearLayout l,String label,Runnable click){Button b=new Button(this);b.setText(label);b.setOnClickListener(v->click.run());l.addView(b);return b;}
  @Override protected void onStart(){super.onStart();foreground=true;if(net!=null)worker(()->{if(ws==null)connectRoom();});}
  @Override protected void onStop(){foreground=false;if(!picker&&net!=null)worker(()->disconnect("离开页面，传输已结束"));super.onStop();}
  @Override protected void onDestroy(){if(net!=null){worker(()->{disconnect("已离开",true);net.close();});io.shutdown();}else io.shutdownNow();super.onDestroy();}
  private interface Work{void run()throws Exception;}
  private void guard(Work w){try{w.run();}catch(Exception e){end("传输未完成："+(e instanceof ChatNet.ApiError?e.getMessage():"连接、协议或文件访问失败"),true);}}
  private void worker(Work w){try{io.execute(()->guard(w));}catch(RejectedExecutionException ignored){}}
  private void show(String message){if(status==null)return;Transfer s=active;boolean available=ready&&!peers.isEmpty()&&s==null, canRelay=relayAvailable&&s==null;
    String phase=s==null?"":s.phase;
    runOnUiThread(()->{if(isDestroyed())return;status.setText(message);send.setEnabled(available);relay.setEnabled(canRelay);if(!canRelay&&s==null)relay.setChecked(false);
      accept.setVisibility("invite".equals(phase)?android.view.View.VISIBLE:android.view.View.GONE);
      save.setVisibility("save".equals(phase)?android.view.View.VISIBLE:android.view.View.GONE);
      cancel.setVisibility(s!=null?android.view.View.VISIBLE:android.view.View.GONE);
    });}
  private String mode(boolean value){return value?"服务器中继":"P2P 直连";}
  private void idle(){show(ready?(peers.isEmpty()?"等待对方进入房间":"请选择文件，仅对方在线时可接收") :"房间未连接，请返回后重试");}
  private void choosePeer(boolean useRelay){worker(()->{
    if(!ready||active!=null||useRelay&&!relayAvailable)return;
    String[] ids=peers.keySet().toArray(new String[0]), labels=peers.values().toArray(new String[0]);
    if(ids.length==0)return;
    runOnUiThread(()->{if(!foreground||isFinishing())return;new AlertDialog.Builder(this).setTitle("选择接收者 · "+mode(useRelay)).setItems(labels,(d,n)->{
      pendingPeer=ids[n];pendingRelay=useRelay;launch(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),OPEN);
    }).setNegativeButton("取消",null).show();});
  });}
  private void launch(Intent i,int code){picker=true;try{startActivityForResult(i,code);}catch(android.content.ActivityNotFoundException e){picker=false;worker(()->end("设备没有可用的系统文件选择器",true));}}
  @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);picker=false;
    final Uri supplied=result==RESULT_OK&&data!=null?data.getData():null;
    final Uri uri=supplied!=null&&"content".equals(supplied.getScheme())?supplied:null;
    final String peer=pendingPeer;final boolean useRelay=pendingRelay;pendingPeer=null;
    worker(()->{
      if(request==OPEN){if(uri==null)return;if(!ready||!peers.containsKey(peer)||active!=null||useRelay&&!relayAvailable){show("对方或房间状态已变化，请重试");return;}
        String name;long size;try(Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE},null,null,null)){
          if(c==null||!c.moveToFirst()||c.isNull(1)){show("文件提供方未报告大小，请先保存到本机后重试");return;}name=fileName(c.getString(0));size=c.getLong(1);}
        if(size<0||size>MAX_SAFE){show("文件大小无法由传输协议表示");return;}
        Transfer s=new Transfer(peer,UUID.randomUUID().toString(),true,useRelay,"waiting");active=s;s.length=size;s.name=name;
        s.in=getContentResolver().openInputStream(uri);require(s.in!=null);signal(s,"invite",null);show("等待 "+peers.get(peer)+" 接受 · "+mode(s.relay));return;
      }
      if(request==SAVE){Transfer s=active;if(s==null||!s.phase.equals("picking")){if(uri!=null&&!removeDestination(uri))show("传输已结束；保存位置可能有空文件");return;}
        if(uri==null){end("已取消保存",true);return;}
        s.destination=uri;s.out=getContentResolver().openOutputStream(uri,"wt");require(s.out!=null);
        s.phase="receiving";s.last=SystemClock.elapsedRealtime();sendJson(s,new JSONObject().put("op","ready"));progress(s);}
    });
  }
  private void connectRoom(){
    ws=net.socket(room,new WebSocketListener(){
      @Override public void onMessage(WebSocket w,String text){if(text.length()<=1048576)worker(()->{if(w==ws)event(new JSONObject(text));});}
      @Override public void onClosed(WebSocket w,int code,String why){worker(()->{if(w==ws)disconnect("房间连接已结束");});}
      @Override public void onFailure(WebSocket w,Throwable t,Response r){worker(()->{if(w==ws)disconnect("无法连接房间；请返回后重试");});}
    });ping=SystemClock.elapsedRealtime()+25000;
  }
  private void event(JSONObject v)throws Exception{
    switch(v.optString("type")){
      case "ready":ready=!v.optString("livePeer").isEmpty();lease=SystemClock.elapsedRealtime()+Math.max(0,v.optLong("liveLease"));relayAvailable=v.optBoolean("liveRelay");idle();return;
      case "presence":{
        peers.clear();JSONArray list=v.optJSONArray("livePeers");if(list!=null)for(int i=0;i<list.length();i++){
          JSONObject p=list.optJSONObject(i);if(p==null||session.equals(p.optString("id")))continue;
          String id=p.optString("peer");if(id.length()!=36)continue;
          peers.put(id,SessionIdentity.label(p.optString("nickname"),p.optString("id"))+" · "+id.substring(0,6));}
        if(active!=null&&!peers.containsKey(active.peer))end("对方已离线",false);else if(active==null)idle();return;
      }
      case "live":break;
      default:return;
    }
    if(!ready)return;
    String from=v.optString("from"), key=v.optString("key"), op=v.optString("op");
    if(!peers.containsKey(from)||key.length()!=36)return;
    Transfer s=active;
    if(op.equals("invite")){
      boolean rel=v.optString("mode").equals("relay");
      Transfer n=new Transfer(from,key,false,rel,"invite");
      if(s!=null||picker||!foreground||!v.optString("kind").equals("file")||rel&&!relayAvailable){signal(n,"end",null);return;}
      active=n;show(peers.get(from)+" 邀请你接收文件 · "+mode(rel));return;
    }
    if(s==null||!s.peer.equals(from)||!s.key.equals(key))return;
    if(op.equals("end")){end("对方取消或结束了传输",false);return;}
    if(op.equals("accept")&&s.phase.equals("waiting")){s.phase="negotiating";connectPeer(s);DataChannel.Init init=new DataChannel.Init();init.ordered=true;channel(s,s.pc.createDataChannel("live-file",init));s.pc.createOffer(sdp(s,"offer",true),new MediaConstraints());return;}
    if(op.equals("offer")&&s.phase.equals("awaitOffer")){String raw=v.getString("sdp");validateSdp(raw,s.relay);s.phase="negotiating";connectPeer(s);s.pc.setRemoteDescription(sdp(s,"createAnswer",false),new SessionDescription(SessionDescription.Type.OFFER,raw));return;}
    if(op.equals("answer")&&s.phase.equals("awaitAnswer")){String raw=v.getString("sdp");validateSdp(raw,s.relay);s.phase="connected";s.pc.setRemoteDescription(sdp(s,"",false),new SessionDescription(SessionDescription.Type.ANSWER,raw));}
  }
  private void connectPeer(Transfer s)throws Exception{
    NativeCallSession.initWebRtc(getApplicationContext());
    List<PeerConnection.IceServer> servers=new ArrayList<>();
    if(s.relay){JSONArray arr=net.api("/api/r/"+room+"/live-relay",new JSONObject()).getJSONArray("iceServers");
      for(int i=0;i<arr.length();i++){JSONObject obj=arr.getJSONObject(i);Object urls=obj.get("urls");List<String> turn=new ArrayList<>();
        if(urls instanceof JSONArray){JSONArray a=(JSONArray)urls;for(int j=0;j<a.length();j++)addTurn(turn,a.getString(j));}else if(urls instanceof String)addTurn(turn,(String)urls);
        if(!turn.isEmpty())servers.add(PeerConnection.IceServer.builder(turn).setUsername(obj.getString("username")).setPassword(obj.getString("credential")).createIceServer());}require(!servers.isEmpty());
    }else servers.add(PeerConnection.IceServer.builder("stun:stun.cloudflare.com:3478").createIceServer());
    if(!foreground)throw new IOException("已离开前台");
    s.factory=PeerConnectionFactory.builder().createPeerConnectionFactory();
    PeerConnection.RTCConfiguration c=new PeerConnection.RTCConfiguration(servers);
    c.sdpSemantics=PeerConnection.SdpSemantics.UNIFIED_PLAN;c.iceTransportsType=s.relay?PeerConnection.IceTransportsType.RELAY:PeerConnection.IceTransportsType.ALL;
    s.pc=s.factory.createPeerConnection(c,new PeerConnection.Observer(){
      public void onSignalingChange(PeerConnection.SignalingState x){}
      public void onIceConnectionChange(PeerConnection.IceConnectionState x){if(x==PeerConnection.IceConnectionState.FAILED)worker(()->{if(active==s)end("无法建立所选连接方式",true);});}
      public void onIceConnectionReceivingChange(boolean b){}
      public void onIceGatheringChange(PeerConnection.IceGatheringState x){if(x==PeerConnection.IceGatheringState.COMPLETE)worker(()->{if(active==s)sendSdp(s);});}
      public void onIceCandidate(IceCandidate x){}
      public void onIceCandidatesRemoved(IceCandidate[] x){}
      public void onAddStream(MediaStream stream){}
      public void onRemoveStream(MediaStream stream){}
      public void onRenegotiationNeeded(){}
      public void onDataChannel(DataChannel dc){worker(()->{if(active!=s||s.outgoing||s.dc!=null||!dc.label().equals("live-file")){dc.close();dc.dispose();return;}channel(s,dc);});}
    });require(s.pc!=null);
  }
  private static void addTurn(List<String> result,String url){if(url.startsWith("turn:")||url.startsWith("turns:"))result.add(url);}
  private SdpObserver sdp(Transfer s,String next,boolean creating){return new SdpObserver(){
    public void onCreateSuccess(SessionDescription d){worker(()->{if(active==s&&creating)s.pc.setLocalDescription(sdp(s,next,false),d);});}
    public void onSetSuccess(){worker(()->{if(active!=s)return;if(next.equals("createAnswer"))s.pc.createAnswer(sdp(s,"answer",true),new MediaConstraints());else if(!next.isEmpty()&&s.pc.iceGatheringState()==PeerConnection.IceGatheringState.COMPLETE)sendSdp(s);});}
    public void onCreateFailure(String err){failed();}public void onSetFailure(String err){failed();}
    private void failed(){worker(()->{if(active==s)end("WebRTC 协商失败",true);});}
  };}
  private void sendSdp(Transfer s)throws Exception{
    if(s.gathered||s.pc==null||s.pc.getLocalDescription()==null)return;
    SessionDescription d=s.pc.getLocalDescription();validateSdp(d.description,s.relay);s.gathered=true;
    s.phase=s.outgoing?"awaitAnswer":"connected";signal(s,d.type==SessionDescription.Type.OFFER?"offer":"answer",new JSONObject().put("sdp",d.description));
  }
  static void validateSdp(String raw,boolean relay)throws IOException{
    require(raw.startsWith("v=0")&&raw.length()<=31000);int media=0;boolean hasRelay=false;
    for(String line:raw.split("\\r?\\n")){if(line.startsWith("m=")){media++;require(line.startsWith("m=application "));}
      if(line.startsWith("a=candidate:")){String[] words=line.trim().split(" +");require(words.length>7&&words[6].equals("typ")&&Arrays.asList("host","srflx","prflx","relay").contains(words[7]));boolean isRelay=words[7].equals("relay");require(isRelay==relay);hasRelay|=isRelay;}}
    require(media==1&&(!relay||hasRelay));
  }
  private void channel(Transfer s,DataChannel dc)throws Exception{
    require(dc!=null);s.dc=dc;dc.registerObserver(new DataChannel.Observer(){
      public void onBufferedAmountChange(long prev){}
      public void onStateChange(){worker(()->state(s));}
      public void onMessage(DataChannel.Buffer b){
        int n=b.data.remaining();boolean binary=b.binary;if(s.overflow.get())return;
        if(n<1||n>(binary?CHUNK:1024)||s.queued.addAndGet(n)>WINDOW+16384){
          if(s.overflow.compareAndSet(false,true))worker(()->{if(active==s)end("收到无效文件分块",true);});return;
        }
        byte[] buf=new byte[n];b.data.get(buf);worker(()->{try{if(active==s)packet(s,buf,binary);}finally{s.queued.addAndGet(-n);}});
      }
    });state(s);
  }
  private void state(Transfer s)throws Exception{
    if(active!=s||s.dc==null)return;
    if(s.dc.state()==DataChannel.State.CLOSED){end("文件连接已结束",false);return;}
    if(s.dc.state()==DataChannel.State.OPEN&&s.outgoing&&s.phase.equals("connected")){
      s.phase="meta";sendJson(s,new JSONObject().put("op","file").put("name",s.name).put("size",s.length));show("等待对方选择保存位置");}
  }
  private void packet(Transfer s,byte[] data,boolean binary)throws Exception{
    if(!foreground&&!picker){end("已离开前台",true);return;}
    if(binary){require(!s.outgoing&&s.phase.equals("receiving")&&data.length<=s.length-s.written);
      s.out.write(data);s.written+=data.length;sendJson(s,new JSONObject().put("op","ack").put("offset",s.written));progress(s);return;}
    JSONObject v=new JSONObject(new String(data,StandardCharsets.UTF_8));String op=v.optString("op");
    if(!s.outgoing&&s.phase.equals("connected")&&op.equals("file")){
      s.length=number(v,"size");s.name=fileName(v.getString("name"));s.phase="save";s.last=SystemClock.elapsedRealtime();show(s.name+" · "+s.length+" 字节 · "+mode(s.relay));return;}
    if(s.outgoing&&s.phase.equals("meta")&&op.equals("ready")){s.phase="sending";progress(s);return;}
    if(s.outgoing&&(s.phase.equals("sending")||s.phase.equals("final"))&&op.equals("ack")){long n=number(v,"offset");require(n>s.ack&&n<=s.written);s.ack=n;progress(s);return;}
    if(!s.outgoing&&s.phase.equals("receiving")&&op.equals("end")){require(s.length==s.written&&s.out!=null);s.out.close();s.out=null;s.destination=null;
      s.phase="saved";sendJson(s,new JSONObject().put("op","done"));show("已保存 "+s.name);s.last=SystemClock.elapsedRealtime();return;}
    if(s.outgoing&&s.phase.equals("final")&&s.ack==s.length&&op.equals("done")){end("对方已保存 "+s.name,true);return;}
    throw new IOException("文件协议状态错误");
  }
  private void tick()throws Exception{
    long now=SystemClock.elapsedRealtime();if(ws!=null&&now>=ping){if(!ws.send("ping")){disconnect("房间连接已中断");return;}ping=now+25000;}
    if(ready&&now>=lease){disconnect("房间授权已过期");return;}
    Transfer s=active;if(s==null)return;if(now-s.last>=IDLE){end("长时间没有进展，已取消",true);return;}
    if(!s.phase.equals("sending"))return;
    if(!foreground){end("已离开前台",true);return;}
    while(foreground&&s.written<s.length&&s.written-s.ack<WINDOW&&s.dc.bufferedAmount()<WINDOW){
      int count=(int)Math.min(Math.min(CHUNK,s.length-s.written),WINDOW-(s.written-s.ack));byte[] buf=new byte[count];
      int n=s.in.read(buf);require(n>0);require(s.dc.send(new DataChannel.Buffer(ByteBuffer.wrap(buf,0,n),true)));s.written+=n;}
    if(foreground&&s.written==s.length){require(s.in.read()==-1);s.in.close();s.in=null;s.phase="final";sendJson(s,new JSONObject().put("op","end"));}
  }
  private void progress(Transfer s){long now=SystemClock.elapsedRealtime();boolean draw=now-s.drawn>180||s.outgoing&&s.ack==s.length||!s.outgoing&&s.written==s.length;s.last=now;
    if(draw){s.drawn=now;show((s.outgoing?"已确认发送 ":"已接收 ")+(s.outgoing?s.ack:s.written)+" / "+s.length+" 字节 · "+mode(s.relay));}}
  private void signal(Transfer s,String op,JSONObject fields)throws JSONException,IOException{
    JSONObject v=fields==null?new JSONObject():fields;v.put("type","live").put("to",s.peer).put("key",s.key).put("op",op);
    if(op.equals("invite"))v.put("kind","file").put("mode",s.relay?"relay":"direct");require(ws!=null&&ws.send(v.toString()));}
  private static void sendJson(Transfer s,JSONObject v)throws IOException{require(s.dc!=null&&s.dc.send(new DataChannel.Buffer(ByteBuffer.wrap(v.toString().getBytes(StandardCharsets.UTF_8)),false)));}
  private void disconnect(String msg){disconnect(msg,false);}
  private void disconnect(String msg,boolean notify){end(msg,notify);ready=false;relayAvailable=false;peers.clear();WebSocket old=ws;ws=null;if(old!=null)old.close(1000,"离开大文件页");show(msg);}
  private void end(String message,boolean notify){Transfer s=active;active=null;
    if(s!=null){if(notify)try{signal(s,"end",null);}catch(Exception ignored){} if(s.phase.equals("saved"))message="已保存 "+s.name;
      if(s.dc!=null){s.dc.unregisterObserver();s.dc.close();s.dc.dispose();}if(s.pc!=null)s.pc.dispose();if(s.factory!=null)s.factory.dispose();
      close(s.in);close(s.out);if(s.destination!=null&&!removeDestination(s.destination))message+="；保存位置可能有未完成文件";}
    show(message);
  }
  private boolean removeDestination(Uri uri){try{return DocumentsContract.deleteDocument(getContentResolver(),uri);}catch(Exception ignored){return false;}}
  static long number(JSONObject object,String key)throws Exception{Object v=object.get(key);require(v instanceof Number);double n=((Number)v).doubleValue();require(Double.isFinite(n)&&n>=0&&n<=MAX_SAFE&&n==Math.floor(n));return (long)n;}
  static String fileName(String s){if(s==null)return "download";String n=s.replaceAll("[<>:\"/\\\\|?*\\p{Cntrl}\\u202a-\\u202e\\u2066-\\u2069]","_").trim().replaceAll("[. ]+$","");int end=n.offsetByCodePoints(0,Math.min(150,n.codePointCount(0,n.length())));return end==0?"download":n.substring(0,end);}
  private static void close(Closeable c){if(c!=null)try{c.close();}catch(IOException ignored){}}
  private static void require(boolean ok)throws IOException{if(!ok)throw new IOException("无效协议或连接");}
}
