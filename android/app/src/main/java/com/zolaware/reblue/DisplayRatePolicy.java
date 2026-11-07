package com.zolaware.reblue;

final class DisplayRatePolicy {
  static int choose(float[] rates,int target) {
    if(target<=0)return -1;
    int best=-1;float lowest=Float.MAX_VALUE;
    // Choose the lowest exact multiple of the content rate. 60 FPS on a
    // 60/120 panel uses 60, rather than keeping 120 needlessly active.
    for(int i=0;i<rates.length;i++){
      float hz=rates[i];if(!Float.isFinite(hz)||hz<=0)continue;
      int multiple=Math.round(hz/target);
      if(multiple>=1&&Math.abs(hz-target*multiple)<0.5f&&hz<lowest){best=i;lowest=hz;}
    }
    if(best>=0)return best;
    // Unsupported targets never invent a display mode: closest rate above,
    // or the fastest available when the panel cannot reach the target.
    float above=Float.MAX_VALUE,fastest=0;int fallback=-1;
    for(int i=0;i<rates.length;i++){
      float hz=rates[i];if(!Float.isFinite(hz)||hz<=0)continue;
      if(hz>fastest){fastest=hz;fallback=i;}
      if(hz>=target-0.5f&&hz<above){above=hz;best=i;}
    }
    return best>=0?best:fallback;
  }
}
