package com.lyrnox.qingliao;

import java.io.IOException;
import org.json.JSONObject;

/** JVM check of the native side's pure protocol validators; no Android lifecycle or JNI. */
public final class LiveFileContractCheck {
  interface Attempt {void run()throws Exception;}
  private static void check(boolean valid){if(!valid)throw new AssertionError();}
  private static void reject(Attempt attempt)throws Exception {
    try{attempt.run();}catch(IOException expected){return;}
    throw new AssertionError("accepted invalid input");
  }
  private static String candidate(String type){return "a=candidate:1 1 udp 1 192.0.2.1 49000 typ "+type+"\r\n";}
  public static void main(String[] args)throws Exception {
    String file="v=0\r\nm=application 9 UDP/DTLS/SCTP webrtc-datachannel\r\n";
    LiveFileActivity.validateSdp(file+candidate("host"),false);
    LiveFileActivity.validateSdp(file+candidate("relay"),true);
    reject(()->LiveFileActivity.validateSdp(file+candidate("relay"),false));
    reject(()->LiveFileActivity.validateSdp(file+candidate("host")+candidate("relay"),true));
    reject(()->LiveFileActivity.validateSdp(file,true));
    reject(()->LiveFileActivity.validateSdp(file+"m=video 9 UDP/TLS/RTP/SAVPF 96\r\n",false));
    check(LiveFileActivity.number(new JSONObject("{\"size\":4294967319}"),"size")==4294967319L);
    reject(()->LiveFileActivity.number(new JSONObject("{\"size\":9007199254740992}"),"size"));
    reject(()->LiveFileActivity.number(new JSONObject("{\"size\":0.5}"),"size"));
    reject(()->LiveFileActivity.number(new JSONObject("{\"size\":\"42\"}"),"size"));
    check(LiveFileActivity.fileName("../x\\y\u202ez").equals(".._x_y_z"));
    check(LiveFileActivity.fileName("...").equals("download"));
    String video="v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\n";
    String send="a=sendonly\r\n", receive="a=recvonly\r\n";
    LiveFileActivity.validateSdp(video+send+candidate("host"),false,true,true);
    LiveFileActivity.validateSdp(video+receive+candidate("relay"),true,true,false);
    reject(()->LiveFileActivity.validateSdp(video+send+candidate("relay"),true,true,false));
    reject(()->LiveFileActivity.validateSdp(video+"a=sendrecv\r\n"+candidate("host"),false,true,false));
    reject(()->LiveFileActivity.validateSdp(video+candidate("host"),false,true,false));
    reject(()->LiveFileActivity.validateSdp(video+receive+receive+candidate("host"),false,true,false));
    reject(()->LiveFileActivity.validateSdp(video+receive+candidate("host")+"m=audio 9 UDP/TLS/RTP/SAVPF 111\r\n",false,true,false));
    reject(()->LiveFileActivity.validateSdp(video+receive+candidate("host")+file,false,true,false));
    reject(()->LiveFileActivity.validateSdp(video+receive+candidate("relay"),false,true,false));
    reject(()->LiveFileActivity.validateSdp(video+receive+candidate("host")+candidate("relay"),true,true,false));
    int[] tall=LiveFileActivity.screenSize(1080,2400),wide=LiveFileActivity.screenSize(2400,1080);
    check(tall[0]==576&&tall[1]==1280);
    check(wide[0]==1280&&wide[1]==576);
    System.out.println("24 Android live-file and screen protocol checks passed (JVM)");
  }
}
