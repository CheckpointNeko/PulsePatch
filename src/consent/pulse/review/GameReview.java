package pulse.review;

import java.io.IOException;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import static pulse.review.Consent.*;

/**
 * Client only. Use the game's own ConfirmScreen, narration, input and buttons. Resolve the
 * small set of names at runtime so one Java 8 implementation covers all three namespaces.
 */
final class GameReview {
    private final Review review;
    private final Object game,host;
    private final Field screen;
    private final Method getScreen,setScreen,literal;
    private final Constructor<?> legacyText,confirm;
    private final Class<?> disconnected;
    private final int mapping;
    private Object previous,visible;
    private boolean navigation=true,closing,returned;
    private int page,detail=-1,stage,width,height;
    private long opened;
    private final List<String> pages=new ArrayList<>();
    private final List<Integer> first=new ArrayList<>();
    private final String summary;

    static void open(int mapping,Review review)throws IOException{
        try{
            GameReview ui=new GameReview(mapping,review);
            Thread watcher=new Thread(ui::watch,"PulsePatch screen");
            watcher.setDaemon(true);watcher.start();
        }catch(Exception|LinkageError error){throw new IOException(UNAVAILABLE,error);}
    }
    private String name(String named,String fabric,String srg){
        return mapping==INTERMEDIARY?fabric:mapping==SRG?srg:named;
    }
    private Class<?> type(String named,String fabric)throws ClassNotFoundException{
        return Class.forName("net.minecraft."+(mapping==INTERMEDIARY?fabric:named));
    }
    private GameReview(int mapping,Review review)throws Exception{
        this.mapping=mapping;this.review=review;
        if(review.trust())stage=1;
        Class<?> mc=type("client.Minecraft","class_310");
        Class<?> base=type("client.gui.screens.Screen","class_437");
        Class<?> dialog=type("client.gui.screens.ConfirmScreen","class_410");
        Class<?> text=type("network.chat.Component","class_2561");
        disconnected=type("client.gui.screens.DisconnectedScreen","class_419");
        game=mc.getMethod(name("getInstance","method_1551","m_91087_")).invoke(null);
        if(!(game instanceof Executor))throw new IOException(UNAVAILABLE);
        Field field=null;
        try{field=mc.getField(name("screen","field_1755","f_91080_"));}
        catch(NoSuchFieldException newer){if(mapping!=NAMED)throw newer;}
        // Newer unobfuscated clients moved screen ownership from Minecraft to Minecraft.gui.
        screen=field;
        host=field==null?mc.getField("gui").get(game):game;
        getScreen=field==null?host.getClass().getMethod("screen"):null;
        setScreen=host.getClass().getMethod(name("setScreen","method_1507","m_91152_"),base);
        Method factory=null;
        try{factory=text.getMethod(name("literal","method_43470","m_237113_"),String.class);}
        catch(NoSuchMethodException old){if(mapping!=INTERMEDIARY)throw old;}
        literal=factory;
        legacyText=factory==null?Class.forName("net.minecraft.class_2585").getConstructor(String.class):null;
        Class<?> callback=Class.forName("it.unimi.dsi.fastutil.booleans.BooleanConsumer");
        Constructor<?> constructor;
        try{constructor=dialog.getConstructor(callback,text,text,text,text);}
        catch(NoSuchMethodException old){constructor=dialog.getConstructor(callback,text,text,String.class,String.class);}
        confirm=constructor;
        long bytes=0;
        int added=0,lines=0;
        StringBuilder body=new StringBuilder();
        for(int i=0;i<review.mods.size();i++){
            Mod m=review.mods.get(i);
            bytes+=m.bytes;
            if(m.installed.isEmpty())added++;
            String row=(m.installed.isEmpty()?"新增  ":"更新  ")+m.id+"   "+
                    (m.installed.isEmpty()?"":plain(m.installed)+" → ")+plain(m.version)+"   "+size(m.bytes);
            int need=1+row.length()/43;
            if(lines>0&&lines+need>5){pages.add(body.toString());lines=0;body.setLength(0);}
            if(lines==0)first.add(i);
            body.append(compact(row,120)).append('\n');lines+=need;
        }
        pages.add(body.toString());
        summary="新增 "+added+" 项   ·   变更 "+(review.mods.size()-added)+" 项   ·   "+size(bytes);
    }

    private static String plain(String s){return s.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}§]","?");}
    private static String compact(String s,int max){return s.length()<=max?s:s.substring(0,max-1)+"…";}
    private static String size(long n){
        if(n<1024)return n+" B";
        return String.format(Locale.ROOT,n<1048576?"%.1f KiB":"%.2f MiB",n<1048576?n/1024.0:n/1048576.0);
    }
    private Object text(String value)throws Exception{
        return literal!=null?literal.invoke(null,value):legacyText.newInstance(value);
    }
    private Object callback(Class<?> api,Consumer<Object> action){
        return Proxy.newProxyInstance(api.getClassLoader(),new Class<?>[]{api},(obj,method,args)->{
            if(method.getDeclaringClass()==Object.class){
                if(method.getName().equals("equals"))return obj==args[0];
                if(method.getName().equals("hashCode"))return System.identityHashCode(obj);
                return "PulsePatch";
            }
            if(args!=null&&args.length==1)action.accept(args[0]);
            return null;
        });
    }
    // The watcher posts at most one task at a time. All screen reads, writes and callbacks
    // run on the Minecraft thread, including closing a review after cancellation or timeout.
    private void watch(){
        try{
            while(true){
                FutureTask<Boolean> task=new FutureTask<>(this::tick);
                ((Executor)game).execute(task);
                if(!task.get())return;
                Thread.sleep(100);
            }
        }catch(Exception|LinkageError error){review.fail(error);}
    }
    private Object current()throws Exception{return screen==null?getScreen.invoke(host):screen.get(host);}
    private Class<?> base(){return setScreen.getParameterTypes()[0];}
    private boolean tick()throws Exception{
        Object current=current();
        if(review.answer.isDone()||review.expired()){
            if(visible!=null&&current==visible)setScreen.invoke(host,previous);
            review.finish(false);return false;
        }
        if(visible==null){
            previous=current;show();
        }else if(current!=visible){
            // While the player is reading, an older server can release the login socket.
            if(review.detached&&!returned&&disconnected.isInstance(current)){
                returned=true;previous=current;show();
            }else{review.finish(false);return false;}
        }else if(review.detached&&!detachedShown||navigation&&stage==0&&(width!=width()||height!=height())){show();}
        return true;
    }
    private boolean detachedShown;
    private void end(boolean allow)throws Exception{
        closing=true;
        if(current()!=visible){review.finish(false);return;}
        setScreen.invoke(host,previous);
        review.finish(allow);
    }
    private void choose(Object owner,boolean yes){
        try{
            if(closing||owner!=visible||current()!=owner||review.answer.isDone())return;
            if(!yes||review.expired()){end(false);return;}
            if(stage==1){
                // A double-click or held Enter while paging must not confirm the second step.
                if(System.nanoTime()-opened>=TimeUnit.MILLISECONDS.toNanos(800))end(true);
                return;
            }
            if(detail>=0)detail=-1;
            else if(!navigation&&page+1<pages.size())page++;
            else stage=1;
            show();
        }catch(Exception|LinkageError error){review.fail(error);}
    }

    private void show()throws Exception{
        String title,body,yes;
        detachedShown=review.detached;
        String hint=detachedShown?"登录已暂停。同意后请在 2 分钟内重连。":"5 分钟未确认将自动拒绝。";
        if(review.trust()){
            title="PulsePatch  |  首次信任服务器？";
            body=review.server+"\nSHA-256\n"+review.identity.substring(0,32)+"\n"+review.identity.substring(32)+
                    "\n请通过其他可信渠道向服主核对以上指纹。\n不一致或无法确认时，请拒绝。\n仅保存身份，下载模组还需另行确认。\n"+hint;
            yes="已核对，信任此服务器";
        }else if(stage==1){
            title="PulsePatch  |  仅允许本次"+(review.install?"安装":"下载")+"？";
            body=review.server+"\n"+summary+"\n\n模组可执行代码、读取文件或窃取账号。\n加密与校验无法保证模组没有病毒。\n"+
                    (review.install?"退出游戏时安装，并删除被替换的旧版本。":"仅保存至 pulsepatch-downloads，不自动安装。")+
                    "\n请只接受可信来源的文件。\n"+hint;
            yes=review.install?"我信任来源，同意安装":"我信任来源，同意下载";
        }else if(detail>=0){
            Mod m=review.mods.get(detail);
            title="PulsePatch  |  文件 "+(detail+1)+" / "+review.mods.size();
            body=m.id+"\n本地  "+(m.installed.isEmpty()?"未安装":plain(m.installed))+"\n服务器  "+plain(m.version)+
                    "\n"+m.bytes+" B   ·   SHA-256\n"+m.hash.substring(0,32)+"\n"+m.hash.substring(32);
            yes="返回清单";
        }else{
            title="PulsePatch  |  模组清单   "+(page+1)+" / "+pages.size();
            body=review.server+"    "+summary+"\n\n"+pages.get(page)+"\n"+hint;
            yes=!navigation&&page+1<pages.size()?"下一页":"继续确认 ("+review.mods.size()+" 项)";
        }
        Class<?>[] params=confirm.getParameterTypes();
        Object[] owner=new Object[1];
        Object action=callback(params[0],value->choose(owner[0],Boolean.TRUE.equals(value)));
        boolean strings=params[3]==String.class;
        visible=owner[0]=confirm.newInstance(action,text(title),text(body),strings?yes:text(yes),
                strings?"拒绝":text("拒绝"));
        opened=System.nanoTime();
        setScreen.invoke(host,visible);
        if(current()!=visible){review.finish(false);return;}
        if(navigation&&stage==0){
            try{controls();}
            catch(Exception|LinkageError unavailable){
                // Old mappings may not expose extra buttons. Keep both standard actions and
                // walk forward through the entire list before showing the final confirmation.
                navigation=false;detail=-1;show();
            }
        }
    }

    private int dimension(String named,String modern,String middle,String forge)throws Exception{
        for(String n:new String[]{name(named,modern,forge),middle,named})
            try{return base().getField(n).getInt(visible);}catch(NoSuchFieldException ignored){}
        throw new NoSuchFieldException(named);
    }
    private int width()throws Exception{return dimension("width","field_22789","field_19690","f_96543_");}
    private int height()throws Exception{return dimension("height","field_22790","field_19691","f_96544_");}
    private void controls()throws Exception{
        width=width();height=height();
        int x=width/2,y=height-23;
        boolean files=detail>=0;
        if((files?detail:page)>0)button(x-130,y,files?"< 上一个":"< 上一页",-1);
        if(!files)button(x-40,y,"文件详情",0);
        if(files?detail+1<review.mods.size():page+1<pages.size())button(x+50,y,files?"下一个 >":"下一页 >",1);
    }
    private void button(int x,int y,String label,int delta)throws Exception{
        Object owner=visible;
        Class<?> button=type("client.gui.components.Button","class_4185");
        Class<?> press=type("client.gui.components.Button$OnPress","class_4185$class_4241");
        Object action=callback(press,ignored->{
            try{
                if(closing||owner!=visible||current()!=owner||review.answer.isDone())return;
                if(delta==0)detail=first.get(page);
                else if(detail>=0)detail+=delta;
                else page+=delta;
                show();
            }catch(Exception|LinkageError error){review.fail(error);}
        });
        Object widget=null;
        for(Method m:button.getMethods()){
            Class<?>[] p=m.getParameterTypes();
            if(!Modifier.isStatic(m.getModifiers())||p.length!=2||p[1]!=press)continue;
            Object builder=m.invoke(null,text(label),action);
            Class<?> b=builder.getClass();
            b.getMethod(name("bounds","method_46434","m_252987_"),int.class,int.class,int.class,int.class)
                    .invoke(builder,x,y,80,18);
            widget=b.getMethod(name("build","method_46431","m_253136_")).invoke(builder);
            break;
        }
        if(widget==null){
            Class<?> title=confirm.getParameterTypes()[3];
            widget=button.getConstructor(int.class,int.class,int.class,int.class,title,press)
                    .newInstance(x,y,80,18,title==String.class?label:text(label),action);
        }
        for(Method m:base().getDeclaredMethods()){
            String n=m.getName();
            if((n.equals(name("addRenderableWidget","method_37063","m_142416_"))||n.equals("method_25411")||n.equals("addButton"))
                    &&m.getParameterCount()==1&&m.getParameterTypes()[0].isInstance(widget)){
                m.setAccessible(true);m.invoke(visible,widget);return;
            }
        }
        throw new NoSuchMethodException("addRenderableWidget");
    }
}
