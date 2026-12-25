package pulse.review;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static pulse.review.Consent.*;

/** Run outside Minecraft. A fresh review cannot succeed when the game UI is missing. */
public class ConsentChecks {
    static final String server="127.0.0.1:25565";
    static final Mod original=new Mod("fixture","1","2",44,"digest","old");
    static final List<Mod> mods=Collections.singletonList(original);
    static int passed;
    static void check(boolean ok){if(!ok)throw new AssertionError("Case "+(passed+1));passed++;}
    static void reject(Consent gate,String source,String identity,List<Mod> entries,boolean install)throws Exception{
        try{gate.review(source,identity,entries,install,()->true);throw new AssertionError("unexpected approval");}
        catch(IOException expected){check(UNAVAILABLE.equals(expected.getMessage()));}
    }
    static Consent approved(long age)throws Exception{
        Consent gate=new Consent(NAMED);
        Review r=new Review(server,"key",mods,true);
        r.answer.complete(System.nanoTime()-TimeUnit.SECONDS.toNanos(age));
        var field=Consent.class.getDeclaredField("pending");field.setAccessible(true);field.set(gate,r);
        return gate;
    }
    public static void main(String[] args)throws Exception{
        check(endpoint(new InetSocketAddress(InetAddress.getByAddress("misleading.host",new byte[]{127,0,0,1}),25565)).equals(server));
        reject(new Consent(NAMED),server,"key",mods,true);
        Consent gate=approved(1);
        gate.review(server,"key",mods,true,()->true);check(true);
        reject(gate,server,"key",mods,true);
        reject(approved(121),server,"key",mods,true);
        reject(approved(0),"127.0.0.1:25566","key",mods,true);
        reject(approved(0),server,"other",mods,true);
        reject(approved(0),server,"key",mods,false);
        reject(approved(0),server,"key",Arrays.asList(original,original),true);
        for(Mod changed:new Mod[]{new Mod("different","1","2",44,"digest","old"),
                new Mod("fixture","1","3",44,"digest","old"),new Mod("fixture","1","2",45,"digest","old"),
                new Mod("fixture","1","2",44,"changed","old"),new Mod("fixture","1","2",44,"digest","changed")})
            reject(approved(0),server,"key",Collections.singletonList(changed),true);
        System.out.println("PASS "+passed+" consent checks");
    }
}
