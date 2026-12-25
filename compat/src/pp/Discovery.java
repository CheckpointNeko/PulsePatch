package pp;
import java.io.*;
import java.net.*;
import java.util.*;
import java.security.MessageDigest;
import io.netty.buffer.*;
import io.netty.channel.*;
import io.netty.util.ReferenceCountUtil;
import static pp.Setup.*;

/** One status handshake on the actual game socket address. Never sends a token. */
final class Discovery {
    static final int MAGIC=0x50505431;
    static final byte[] QUERY;
    static {
        byte[] name="pulsepatch.invalid".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        QUERY=new byte[name.length+6];
        QUERY[1]=1;QUERY[2]=(byte)name.length;
        System.arraycopy(name,0,QUERY,3,name.length);
        QUERY[QUERY.length-3]=99;QUERY[QUERY.length-2]=(byte)221;QUERY[QUERY.length-1]=1;
    }
    static String fingerprint(byte[] cert)throws Exception{
        return hex(MessageDigest.getInstance("SHA-256").digest(cert));
    }
    static byte[] response(int port,byte[] cert)throws IOException{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        DataOutputStream out=new DataOutputStream(bytes);
        out.writeInt(MAGIC);out.writeUTF(WIRE);out.writeInt(port);out.writeInt(cert.length);out.write(cert);
        return bytes.toByteArray();
    }
    static final class Handler extends ChannelInboundHandlerAdapter {
        boolean answered;
        @Override public void channelRead(ChannelHandlerContext ctx,Object msg){
            if(answered){ReferenceCountUtil.release(msg);return;}
            byte[] reply=Host.advertisement();
            if(reply!=null&&msg instanceof ByteBuf){
                ByteBuf buf=(ByteBuf)msg;
                if(buf.readableBytes()==QUERY.length){
                    byte[] data=new byte[QUERY.length];buf.getBytes(buf.readerIndex(),data);
                    if(Arrays.equals(data,QUERY)){
                        answered=true;buf.release();
                        ctx.pipeline().firstContext().writeAndFlush(Unpooled.wrappedBuffer(reply)).addListener(ChannelFutureListener.CLOSE);
                        return;
                    }
                }
            }
            ctx.pipeline().remove(this);ctx.fireChannelRead(msg);
        }
    }
    static Properties find(InetSocketAddress game)throws Exception{
        boolean found=false;
        try(Socket s=new Socket()){
            s.connect(game,1500);s.setSoTimeout(2000);
            DataOutputStream out=new DataOutputStream(s.getOutputStream());
            out.writeByte(QUERY.length);out.write(QUERY);out.writeShort(256);out.flush();
            DataInputStream in=new DataInputStream(s.getInputStream());
            if(in.readInt()!=MAGIC)return null;
            found=true;
            check(WIRE.equals(in.readUTF()),"服务器加载器或游戏版本不匹配");
            int port=in.readInt(),size=in.readInt();
            check(port>=1024&&port<=65535&&port!=game.getPort()&&size>0&&size<=4096,"Invalid announcement");
            byte[] cert=new byte[size];in.readFully(cert);
            Properties p=new Properties();
            p.setProperty("certificate",Base64.getEncoder().encodeToString(cert));
            p.setProperty("target",WIRE);p.setProperty("host",game.getAddress().getHostAddress());
            p.setProperty("gamePort",Integer.toString(game.getPort()));p.setProperty("port",Integer.toString(port));
            return p;
        }catch(IOException e){if(found)throw e;return null;}
    }
}
