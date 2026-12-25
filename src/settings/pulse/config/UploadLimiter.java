package pulse.config;

import java.util.concurrent.TimeUnit;

/** One timeline for all payloads on a server. No credit accumulates while idle. */
public final class UploadLimiter {
    private int rate;
    private long tail;
    public synchronized String status(){
        return rate==0?"模组上传限速已关闭":"模组上传限速已开启，合计 "+rate+" KiB/s";
    }
    public synchronized void configure(int kib){
        if(rate!=kib){rate=kib;tail=System.nanoTime();}
    }
    // Reserve once per block. Tick-based senders poll the returned deadline.
    public synchronized long reserve(int bytes){
        long now=System.nanoTime();
        if(rate==0)return now;
        long perSecond=rate*1024L;
        if(now-tail>0)tail=now;
        tail+=(bytes*1000000000L+perSecond-1)/perSecond;
        return tail;
    }
    public void await(int bytes)throws InterruptedException{
        long due=reserve(bytes),left;
        while((left=due-System.nanoTime())>0)TimeUnit.NANOSECONDS.sleep(left);
    }
}
