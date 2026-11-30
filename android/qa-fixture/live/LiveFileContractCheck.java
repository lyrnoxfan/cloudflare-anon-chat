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
    System.out.println("12 Android live-file protocol checks passed (JVM)");
  }
}
