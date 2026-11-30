package com.lyrnox.qingliao;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.IBinder;
import android.util.DisplayMetrics;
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

/** Local UI for dedicated live file transfer and one-way, explicitly authorized screen sharing. */
public final class LiveFileActivity extends Activity {
  private static final int OPEN = 1, SAVE = 2, CHUNK = 16384, WINDOW = 524288;
  private static final int CAPTURE = 3, NOTIFICATION = 4;
  private static final long IDLE = 90000, MAX_SAFE = 9007199254740991L;
  private final ScheduledExecutorService io = Executors.newSingleThreadScheduledExecutor();
  private final Map<String,String> peers = new LinkedHashMap<>();
  private ChatNet net;
  private String room, session;
  private WebSocket ws;
  private boolean ready, relayAvailable, screen;
  private Transfer projectionRequest;
  private long lease, ping, pongDeadline;
  private Transfer active;
  private volatile boolean foreground;
  private volatile boolean picker;
  private TextView status;
  private Button send, accept, save, cancel, capture;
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
    volatile boolean stopped, sharing;
    ServiceConnection projectionBinding;
    boolean bound;
    EglBase egl;
    ScreenCapturerAndroid capturer;
    SurfaceTextureHelper texture;
    VideoSource videoSource;
    VideoTrack videoTrack;
    Transfer(String peer, String key, boolean outgoing, boolean relay, String phase) {
      this.peer=peer; this.key=key; this.outgoing=outgoing; this.relay=relay; this.phase=phase;
    }
  }
  @Override public void onCreate(Bundle state) {
    super.onCreate(state);
    room=getIntent().getStringExtra("room"); session=getIntent().getStringExtra("session");
    if(room==null||!room.matches("[A-Za-z0-9-]{1,80}")||session==null){finish();return;}
    net=new ChatNet(this);
    screen=getIntent().getBooleanExtra("screen",false);
    LinearLayout layout=new LinearLayout(this); layout.setOrientation(LinearLayout.VERTICAL);
    int pad=(int)(20*getResources().getDisplayMetrics().density);layout.setPadding(pad,pad,pad,pad);
    TextView title=new TextView(this);title.setTextSize(24);title.setText(screen?"共享 Android 屏幕":"大文件直传");layout.addView(title);
    status=new TextView(this);status.setText("正在连接房间…");status.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE); layout.addView(status);
    relay=new CheckBox(this);relay.setText("使用服务器中继（仅转发加密流量）");relay.setEnabled(false);layout.addView(relay);
    send=button(layout,screen?"邀请网页端观看":"选择接收者与文件",()->choosePeer(relay.isChecked()));
    accept=button(layout,"接受邀请",()->worker(()->{Transfer s=active;if(s==null||!s.phase.equals("invite"))return;s.phase="awaitOffer";signal(s,"accept",null);show("正在建立连接…");}));
    save=button(layout,"选择保存位置",()->worker(()->{Transfer s=active;if(s==null||!s.phase.equals("save"))return;s.phase="picking";show("等待选择保存位置…");runOnUiThread(()->{
      if(!foreground||isFinishing())return;
      Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,s.name); launch(i,SAVE);
    });}));
    capture=button(layout,"选择要共享的内容",()->worker(()->{
      Transfer s=active;if(s==null||!s.phase.equals("capture")||!foreground)return;
      s.phase="permission";show("等待本机授权…");runOnUiThread(()->requestProjection(s));
    }));
    cancel=button(layout,screen?"立即停止屏幕共享":"拒绝或取消",()->worker(()->end("已取消",true)));
    setContentView(layout);show("正在连接房间…");
    io.scheduleWithFixedDelay(()->guard(this::tick),100,100,TimeUnit.MILLISECONDS);
  }
  private Button button(LinearLayout l,String label,Runnable click){Button b=new Button(this);b.setText(label);b.setOnClickListener(v->click.run());l.addView(b);return b;}
  @Override protected void onStart(){super.onStart();foreground=true;if(net!=null)worker(()->{if(ws==null)connectRoom();});}
  @Override protected void onStop(){foreground=false;if(!picker&&net!=null)worker(()->{if(active==null||!active.sharing)disconnect("离开页面，实时连接已结束");});super.onStop();}
  @Override protected void onDestroy(){if(net!=null){worker(()->{disconnect("已离开",true);net.close();});io.shutdown();}else io.shutdownNow();super.onDestroy();}
  private interface Work{void run()throws Exception;}
  private void guard(Work w){try{w.run();}catch(Exception e){end((screen?"共享未完成：":"传输未完成：")+(e instanceof ChatNet.ApiError?e.getMessage():"连接、协议或文件访问失败"),true);}}
  private void worker(Work w){try{io.execute(()->guard(w));}catch(RejectedExecutionException ignored){}}
  private void show(String message){if(status==null)return;Transfer s=active;boolean available=ready&&!peers.isEmpty()&&s==null, canRelay=relayAvailable&&s==null;
    String phase=s==null?"":s.phase;
    runOnUiThread(()->{if(isDestroyed())return;status.setText(message);send.setEnabled(available);relay.setEnabled(canRelay);if(!canRelay&&s==null)relay.setChecked(false);
      accept.setVisibility("invite".equals(phase)?android.view.View.VISIBLE:android.view.View.GONE);
      save.setVisibility("save".equals(phase)?android.view.View.VISIBLE:android.view.View.GONE);
      capture.setVisibility("capture".equals(phase)?android.view.View.VISIBLE:android.view.View.GONE);
      cancel.setVisibility(s!=null?android.view.View.VISIBLE:android.view.View.GONE);
    });}
  private String mode(boolean value){return value?"服务器中继":"P2P 直连";}
  private void idle(){show(ready?(peers.isEmpty()?"等待对方进入房间":(screen?"选择网页端观看者。仅共享画面，不授予任何控制权限。":"请选择文件，仅对方在线时可接收")) :"房间未连接，请返回后重试");}
  private void choosePeer(boolean useRelay){worker(()->{
    if(!ready||active!=null||useRelay&&!relayAvailable)return;
    String[] ids=peers.keySet().toArray(new String[0]), labels=peers.values().toArray(new String[0]);
    if(ids.length==0)return;
    runOnUiThread(()->{if(!foreground||isFinishing())return;new AlertDialog.Builder(this).setTitle("选择接收者 · "+mode(useRelay)).setItems(labels,(d,n)->{
      if(screen){worker(()->{
        if(!foreground||!ready||active!=null||!peers.containsKey(ids[n])||useRelay&&!relayAvailable)return;
        Transfer s=new Transfer(ids[n],UUID.randomUUID().toString(),true,useRelay,"waiting");active=s;
        signal(s,"invite",null);show("等待 "+peers.get(s.peer)+" 接受 · "+mode(s.relay));
      });return;}
      pendingPeer=ids[n];pendingRelay=useRelay;launch(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),OPEN);
    }).setNegativeButton("取消",null).show();});
  });}
  private void launch(Intent i,int code){picker=true;try{startActivityForResult(i,code);}catch(android.content.ActivityNotFoundException e){picker=false;worker(()->end("设备没有可用的系统文件选择器",true));}}
  @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);picker=false;
    if(request==CAPTURE){
      Transfer s=projectionRequest;projectionRequest=null;
      if(s==null||s.stopped)return;
      if(result!=RESULT_OK||data==null){worker(()->{if(active==s)end("未授权屏幕共享",true);});return;}
      bindProjection(s,data);return;
    }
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
  private void requestProjection(Transfer s){
    if(s.stopped||!foreground||isFinishing())return;
    if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
      projectionRequest=s;requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},NOTIFICATION);return;
    }
    if(!getSystemService(NotificationManager.class).areNotificationsEnabled()){
      worker(()->{if(active==s)end("请启用轻聊通知，以便显示共享状态和停止按钮",true);});return;
    }
    projectionRequest=s;
    try{launch(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(),CAPTURE);}
    catch(RuntimeException e){projectionRequest=null;worker(()->{if(active==s)end("无法打开 Android 屏幕共享授权",true);});}
  }
  @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){
    super.onRequestPermissionsResult(request,permissions,results);
    if(request!=NOTIFICATION)return;
    Transfer s=projectionRequest;projectionRequest=null;if(s==null||s.stopped)return;
    if(results.length==1&&results[0]==PackageManager.PERMISSION_GRANTED)requestProjection(s);
    else worker(()->{if(active==s)end("未启用共享通知，未开始捕获画面",true);});
  }
  private void bindProjection(Transfer s,Intent grant){
    if(s.stopped||isFinishing())return;
    ServiceConnection connection=new ServiceConnection(){
      @Override public void onServiceConnected(ComponentName name,IBinder binder){
        if(s.stopped||!foreground||isFinishing()){stopProjection(s);return;}
        try{
          if(!((ScreenShareService.Local)binder).begin(()->stopProjection(s))){stopProjection(s);return;}
          s.sharing=true;
          worker(()->{if(active==s&&!s.stopped)offerScreen(s,grant);});
        }catch(RuntimeException e){stopProjection(s);}
      }
      @Override public void onServiceDisconnected(ComponentName name){stopProjection(s);}
      @Override public void onNullBinding(ComponentName name){stopProjection(s);}
      @Override public void onBindingDied(ComponentName name){stopProjection(s);}
    };
    s.projectionBinding=connection;
    try{s.bound=bindService(new Intent(this,ScreenShareService.class),connection,Context.BIND_AUTO_CREATE);}
    catch(RuntimeException e){s.bound=false;}
    if(!s.bound)stopProjection(s);
  }
  private void stopProjection(Transfer s){
    s.stopped=true;
    worker(()->{if(active==s)end("屏幕共享已停止",true);});
  }
  private void offerScreen(Transfer s,Intent grant)throws Exception{
    connectPeer(s);
    if(s.stopped||!s.sharing)return;
    s.texture=SurfaceTextureHelper.create("QingliaoScreen",s.egl.getEglBaseContext());require(s.texture!=null);
    s.videoSource=s.factory.createVideoSource(true);
    s.capturer=new ScreenCapturerAndroid(grant,new MediaProjection.Callback(){
      @Override public void onStop(){stopProjection(s);}
      @Override public void onCapturedContentResize(int width,int height){worker(()->{
        if(Build.VERSION.SDK_INT>=34&&active==s&&!s.stopped&&width>0&&height>0){int[] size=screenSize(width,height);s.capturer.changeCaptureFormat(size[0],size[1],20);}
      });}
    });
    CapturerObserver observer=s.videoSource.getCapturerObserver();
    s.capturer.initialize(s.texture,getApplicationContext(),new CapturerObserver(){
      public void onCapturerStarted(boolean ok){observer.onCapturerStarted(ok);}
      public void onCapturerStopped(){observer.onCapturerStopped();}
      public void onFrameCaptured(VideoFrame frame){if(!s.stopped)observer.onFrameCaptured(frame);}
    });
    DisplayMetrics metrics=new DisplayMetrics();getWindowManager().getDefaultDisplay().getRealMetrics(metrics);
    int[] size=screenSize(metrics.widthPixels,metrics.heightPixels);
    if(s.stopped)return;
    s.capturer.startCapture(size[0],size[1],20);
    s.videoTrack=s.factory.createVideoTrack("screen",s.videoSource);
    require(s.pc.addTransceiver(s.videoTrack,new RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY))!=null);
    if(s.stopped)return;
    s.phase="negotiating";show("已授权屏幕共享，正在连接 · "+mode(s.relay));
    s.pc.createOffer(sdp(s,"offer",true),new MediaConstraints());
  }
  static int[] screenSize(int width,int height){
    double scale=Math.min(1.0,1280.0/Math.max(width,height));
    return new int[]{Math.max(2,((int)(width*scale))&~1),Math.max(2,((int)(height*scale))&~1)};
  }
  private void connectRoom(){
    ws=net.socket(room,new WebSocketListener(){
      @Override public void onMessage(WebSocket w,String text){if(text.length()<=1048576)worker(()->{if(w==ws)event(new JSONObject(text));});}
      @Override public void onClosed(WebSocket w,int code,String why){worker(()->{if(w==ws)disconnect("房间连接已结束");});}
      @Override public void onFailure(WebSocket w,Throwable t,Response r){worker(()->{if(w==ws)disconnect("无法连接房间；请返回后重试");});}
    });long now=SystemClock.elapsedRealtime();ping=now+25000;pongDeadline=now+45000;
  }
  private void event(JSONObject v)throws Exception{
    switch(v.optString("type")){
      case "ready":ready=!v.optString("livePeer").isEmpty();lease=SystemClock.elapsedRealtime()+Math.max(0,v.optLong("liveLease"));relayAvailable=v.optBoolean("liveRelay");idle();return;
      case "pong":pongDeadline=SystemClock.elapsedRealtime()+45000;return;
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
      if(screen)return;
      boolean rel=v.optString("mode").equals("relay");
      Transfer n=new Transfer(from,key,false,rel,"invite");
      if(s!=null||picker||!foreground||!v.optString("kind").equals("file")||rel&&!relayAvailable){signal(n,"end",null);return;}
      active=n;show(peers.get(from)+" 邀请你接收文件 · "+mode(rel));return;
    }
    if(s==null||!s.peer.equals(from)||!s.key.equals(key))return;
    if(op.equals("end")){end("对方取消或结束了传输",false);return;}
    if(op.equals("accept")&&s.phase.equals("waiting")){if(screen){s.phase="capture";show("对方已接受；请在本机选择要共享的内容");return;}s.phase="negotiating";connectPeer(s);DataChannel.Init init=new DataChannel.Init();init.ordered=true;channel(s,s.pc.createDataChannel("live-file",init));s.pc.createOffer(sdp(s,"offer",true),new MediaConstraints());return;}
    if(op.equals("offer")&&s.phase.equals("awaitOffer")){String raw=v.getString("sdp");validateSdp(raw,s.relay);s.phase="negotiating";connectPeer(s);s.pc.setRemoteDescription(sdp(s,"createAnswer",false),new SessionDescription(SessionDescription.Type.OFFER,raw));return;}
    if(op.equals("answer")&&s.phase.equals("awaitAnswer")){String raw=v.getString("sdp");validateSdp(raw,s.relay,screen,false);s.phase="connected";s.pc.setRemoteDescription(sdp(s,"",false),new SessionDescription(SessionDescription.Type.ANSWER,raw));}
  }
  private void connectPeer(Transfer s)throws Exception{
    NativeCallSession.initWebRtc(getApplicationContext());
    List<PeerConnection.IceServer> servers=new ArrayList<>();
    if(s.relay){JSONArray arr=net.api("/api/r/"+room+"/live-relay",new JSONObject()).getJSONArray("iceServers");
      for(int i=0;i<arr.length();i++){JSONObject obj=arr.getJSONObject(i);Object urls=obj.get("urls");List<String> turn=new ArrayList<>();
        if(urls instanceof JSONArray){JSONArray a=(JSONArray)urls;for(int j=0;j<a.length();j++)addTurn(turn,a.getString(j));}else if(urls instanceof String)addTurn(turn,(String)urls);
        if(!turn.isEmpty())servers.add(PeerConnection.IceServer.builder(turn).setUsername(obj.getString("username")).setPassword(obj.getString("credential")).createIceServer());}require(!servers.isEmpty());
    }else servers.add(PeerConnection.IceServer.builder("stun:stun.cloudflare.com:3478").createIceServer());
    if((!foreground&&!s.sharing)||s.stopped)throw new IOException("已离开前台或停止共享");
    PeerConnectionFactory.Builder builder=PeerConnectionFactory.builder();
    if(screen){s.egl=EglBase.create();builder.setVideoEncoderFactory(new DefaultVideoEncoderFactory(s.egl.getEglBaseContext(),true,true));}
    s.factory=builder.createPeerConnectionFactory();
    PeerConnection.RTCConfiguration c=new PeerConnection.RTCConfiguration(servers);
    c.sdpSemantics=PeerConnection.SdpSemantics.UNIFIED_PLAN;c.iceTransportsType=s.relay?PeerConnection.IceTransportsType.RELAY:PeerConnection.IceTransportsType.ALL;
    s.pc=s.factory.createPeerConnection(c,new PeerConnection.Observer(){
      public void onSignalingChange(PeerConnection.SignalingState x){}
      public void onIceConnectionChange(PeerConnection.IceConnectionState x){worker(()->{
        if(active!=s||s.stopped)return;
        if(x==PeerConnection.IceConnectionState.FAILED||screen&&(x==PeerConnection.IceConnectionState.DISCONNECTED||x==PeerConnection.IceConnectionState.CLOSED))end("连接已中断",true);
        else if(screen&&(x==PeerConnection.IceConnectionState.CONNECTED||x==PeerConnection.IceConnectionState.COMPLETED)){s.last=Long.MAX_VALUE;show("正在共享屏幕 · "+mode(s.relay));}
      });}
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
    if(s.stopped||s.gathered||s.pc==null||s.pc.getLocalDescription()==null)return;
    SessionDescription d=s.pc.getLocalDescription();validateSdp(d.description,s.relay,screen,true);s.gathered=true;
    s.phase=s.outgoing?"awaitAnswer":"connected";signal(s,d.type==SessionDescription.Type.OFFER?"offer":"answer",new JSONObject().put("sdp",d.description));
  }
  static void validateSdp(String raw,boolean relay)throws IOException{validateSdp(raw,relay,false,false);}
  static void validateSdp(String raw,boolean relay,boolean screen,boolean offer)throws IOException{
    require(raw.startsWith("v=0")&&raw.length()<=31000);int media=0,directions=0;boolean hasRelay=false;
    for(String line:raw.split("\\r?\\n")){if(line.startsWith("m=")){media++;require(line.startsWith(screen?"m=video ":"m=application "));}
      if(screen&&Arrays.asList("a=sendonly","a=recvonly","a=sendrecv","a=inactive").contains(line)){
        require(media==1&&line.equals(offer?"a=sendonly":"a=recvonly"));directions++;
      }
      if(line.startsWith("a=candidate:")){String[] words=line.trim().split(" +");require(words.length>7&&words[6].equals("typ")&&Arrays.asList("host","srflx","prflx","relay").contains(words[7]));boolean isRelay=words[7].equals("relay");require(isRelay==relay);hasRelay|=isRelay;}}
    require(media==1&&(!relay||hasRelay)&&(!screen||directions==1));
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
    if(screen&&ws!=null&&now>=pongDeadline){disconnect("房间连接失去响应，已停止共享");return;}
    if(ready&&now>=lease){disconnect("房间授权已过期");return;}
    Transfer s=active;if(s==null)return;if(now-s.last>=IDLE){end("长时间没有进展，已取消",true);return;}
    if(screen||!s.phase.equals("sending"))return;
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
    if(op.equals("invite"))v.put("kind",screen?"screen":"file").put("mode",s.relay?"relay":"direct");require(ws!=null&&ws.send(v.toString()));}
  private static void sendJson(Transfer s,JSONObject v)throws IOException{require(s.dc!=null&&s.dc.send(new DataChannel.Buffer(ByteBuffer.wrap(v.toString().getBytes(StandardCharsets.UTF_8)),false)));}
  private void disconnect(String msg){disconnect(msg,false);}
  private void disconnect(String msg,boolean notify){end(msg,notify);ready=false;relayAvailable=false;peers.clear();WebSocket old=ws;ws=null;if(old!=null)old.close(1000,"离开大文件页");show(msg);}
  private void end(String message,boolean notify){Transfer s=active;active=null;
    if(s!=null){s.stopped=true;if(notify)try{signal(s,"end",null);}catch(Exception ignored){} if(s.phase.equals("saved"))message="已保存 "+s.name;
      if(s.dc!=null){s.dc.unregisterObserver();s.dc.close();s.dc.dispose();}if(s.capturer!=null){try{s.capturer.stopCapture();}catch(RuntimeException ignored){}s.capturer.dispose();}
      if(s.pc!=null)s.pc.dispose();if(s.videoTrack!=null)s.videoTrack.dispose();if(s.videoSource!=null)s.videoSource.dispose();
      if(s.texture!=null)s.texture.dispose();if(s.factory!=null)s.factory.dispose();if(s.egl!=null)s.egl.release();
      if(screen)runOnUiThread(()->{if(s.bound){s.bound=false;unbindService(s.projectionBinding);}});
      close(s.in);close(s.out);if(s.destination!=null&&!removeDestination(s.destination))message+="；保存位置可能有未完成文件";}
    show(message);
  }
  private boolean removeDestination(Uri uri){try{return DocumentsContract.deleteDocument(getContentResolver(),uri);}catch(Exception ignored){return false;}}
  static long number(JSONObject object,String key)throws Exception{Object v=object.get(key);require(v instanceof Number);double n=((Number)v).doubleValue();require(Double.isFinite(n)&&n>=0&&n<=MAX_SAFE&&n==Math.floor(n));return (long)n;}
  static String fileName(String s){if(s==null)return "download";String n=s.replaceAll("[<>:\"/\\\\|?*\\p{Cntrl}\\u202a-\\u202e\\u2066-\\u2069]","_").trim().replaceAll("[. ]+$","");int end=n.offsetByCodePoints(0,Math.min(150,n.codePointCount(0,n.length())));return end==0?"download":n.substring(0,end);}
  private static void close(Closeable c){if(c!=null)try{c.close();}catch(IOException ignored){}}
  private static void require(boolean ok)throws IOException{if(!ok)throw new IOException("无效协议或连接");}
}
