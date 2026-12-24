package pulse;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.Identifier;

public final class Handshake {
    public static final Identifier CHANNEL = Identifier.fromNamespaceAndPath("pulsepatch","login_v2");
    public static final int LIST=1, DATA=2, READY=3, WANT=4, NEXT=5, DONE=6, STOP=7;
    public static final int HELLO=8, EXCHANGE=9, PROTECTED=10, COMPARE_ONLY=11;
    // Optional suffix of EXCHANGE. Legacy servers ignore it. Never accept a key on a plaintext LIST.
    public static final int AUTO_CATALOG=12;
    public static final int CHUNK=512*1024, MAX_BATCH=512*1024*1024;
    public static FriendlyByteBuf packet(int opcode) {
        var buf=new FriendlyByteBuf(Unpooled.buffer());
        buf.writeByte(opcode);
        return buf;
    }
    public static FriendlyByteBuf wrap(Distribution.Transport transport,FriendlyByteBuf plain) throws Exception {
        if (transport==null) return plain;
        byte[] body=new byte[plain.readableBytes()];
        plain.readBytes(body);
        plain.release();
        var wire=packet(PROTECTED);
        wire.writeBytes(transport.seal(body));
        return wire;
    }
    public static FriendlyByteBuf unwrap(Distribution.Transport transport,FriendlyByteBuf wire) throws Exception {
        if (transport==null) return wire;
        if (wire.readUnsignedByte()!=PROTECTED) throw new java.io.IOException("Expected encrypted login message");
        byte[] data=new byte[wire.readableBytes()];
        wire.readBytes(data);
        return new FriendlyByteBuf(Unpooled.wrappedBuffer(transport.open(data)));
    }
}
