package pp;
import java.net.*;
import java.nio.file.*;
import io.netty.channel.*;
import io.netty.util.ReferenceCountUtil;
import static pp.Setup.*;
public final class Join extends ChannelOutboundHandlerAdapter {
    private final Object connection;
    private Join(Object conn){connection=conn;}
    public static void attach(ChannelHandlerContext ctx,Object conn){
        if(!(ctx.channel().remoteAddress() instanceof InetSocketAddress))return;
        if(ctx.channel().parent()!=null){
            if(Host.advertisement()!=null&&ctx.pipeline().get("splitter")!=null)
                ctx.pipeline().addAfter("splitter","pulsepatch_discovery",new Discovery.Handler());
            return;
        }
        ctx.pipeline().addBefore(ctx.name(),"pulsepatch_preflight",new Join(conn));
    }
    @Override public void write(ChannelHandlerContext ctx,Object msg,ChannelPromise promise){
        if(!msg.getClass().getName().equals(Names.HELLO)){ctx.write(msg,promise);return;}
        InetSocketAddress address=(InetSocketAddress)ctx.channel().remoteAddress();
        log("Checking before login "+pulse.review.Consent.endpoint(address));
        worker("preflight",()->{
            String reason=null;
            try{
                int n=Sync.run(address,()->ctx.channel().isActive());
                if(n>0)reason="已下载并校验 "+n+" 个模组，请完全退出游戏，等待安装完成再启动。";
            }catch(Exception e){log(e.toString());reason="模组同步未完成，未安装。"+e.getMessage();}
            final String status=reason;
            ctx.executor().execute(()->{
                if(status==null&&ctx.channel().isActive()){
                    ctx.writeAndFlush(msg,promise);
                }else{
                    ReferenceCountUtil.release(msg);promise.trySuccess();
                    if(ctx.channel().isActive())disconnect(ctx,status);
                }
            });
        });
    }
    private void disconnect(ChannelHandlerContext ctx,String reason){
        String text="[PulsePatch] "+reason;
        log(reason);
        // Connection.disconnect can wait for a close future. Do not call it on Netty's event loop.
        worker("notice",()->{
            try{
                Class<?> type=Class.forName(Names.TEXT);
                Object component;
                try{component=type.getMethod(Names.LITERAL,String.class).invoke(null,text);}
                catch(NoSuchMethodException old){component=Class.forName("net.minecraft.class_2585").getConstructor(String.class).newInstance(text);}
                connection.getClass().getMethod(Names.DISCONNECT,type).invoke(connection,component);
            }catch(Exception e){log("Disconnect UI: "+e);ctx.close();}
        });
    }
}
