package pulse;

import java.util.*;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import static pulse.Distribution.*;

public final class ModWire {
    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> channel(String path) {
        return new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("pulsepatch",path+"_v1"));
    }
    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(Listing.TYPE,CustomPacketPayload.codec(Listing::write,Listing::read));
        PayloadTypeRegistry.clientboundPlay().register(Chunk.TYPE,CustomPacketPayload.codec(Chunk::write,Chunk::read));
        PayloadTypeRegistry.serverboundPlay().register(Pull.TYPE,CustomPacketPayload.codec(Pull::write,Pull::read));
        PayloadTypeRegistry.serverboundPlay().register(Ack.TYPE,CustomPacketPayload.codec(Ack::write,Ack::read));
    }
    public record Listing(List<Item> items,byte[] certificate) implements CustomPacketPayload {
        public static final Type<Listing> TYPE = channel("mods");
        public Type<Listing> type() {return TYPE;}
        public void write(FriendlyByteBuf b) {
            b.writeByteArray(certificate);
            b.writeVarInt(items.size());
            for (Item i : items) {
                b.writeUtf(i.id(),64); b.writeUtf(i.version(),128); b.writeVarInt(i.size());
                if (i.size() != 0) { b.writeUtf(i.hash(),64); b.writeByteArray(i.proof()); }
            }
        }
        public static Listing read(FriendlyByteBuf b) {
            byte[] cert = b.readByteArray(160);
            int n = b.readVarInt();
            if (n<0 || n>1024) throw new IllegalArgumentException("Invalid mod count");
            var entries = new TreeMap<String,Item>();
            for (int j=0;j<n;j++) {
                String id = b.readUtf(64), version = b.readUtf(128);
                int size = b.readVarInt();
                Item item = size == 0 ? Item.listed(id,version) : new Item(id,version,size,b.readUtf(64),b.readByteArray(64));
                if (entries.put(id,item)!=null) throw new IllegalArgumentException("Duplicate mod");
            }
            return new Listing(List.copyOf(entries.values()),cert);
        }
    }
    public record Pull(long token,String id,byte[] pub) implements CustomPacketPayload {
        public static final Type<Pull> TYPE = channel("pull");
        public Type<Pull> type() {return TYPE;}
        private void write(FriendlyByteBuf b) {b.writeLong(token); b.writeUtf(id,64); b.writeByteArray(pub);}
        private static Pull read(FriendlyByteBuf b) {return new Pull(b.readLong(),b.readUtf(64),b.readByteArray(96));}
    }
    public record Ack(long token,int next) implements CustomPacketPayload {
        public static final Type<Ack> TYPE = channel("ack");
        public Type<Ack> type() {return TYPE;}
        private void write(FriendlyByteBuf b) {b.writeLong(token); b.writeInt(next);}
        private static Ack read(FriendlyByteBuf b) {return new Ack(b.readLong(),b.readInt());}
    }
    public record Chunk(long token,int number,byte[] salt,byte[] sealed) implements CustomPacketPayload {
        public static final Type<Chunk> TYPE = channel("chunk");
        public Type<Chunk> type() {return TYPE;}
        private void write(FriendlyByteBuf b) {b.writeLong(token); b.writeInt(number); b.writeByteArray(salt); b.writeByteArray(sealed);}
        private static Chunk read(FriendlyByteBuf b) {return new Chunk(b.readLong(),b.readInt(),b.readByteArray(32),b.readByteArray(BLOCK+16));}
    }
}
