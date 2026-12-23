package pulse;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record Notice(Stage stage, Release release) implements CustomPacketPayload {
    public enum Stage {
        RELOAD("正在加载数据包"), RULES("正在应用玩法规则"), DONE("更新完成"),
        UNDO("已回滚"), FAILED("更新失败，已保留原版本"), CURRENT("当前版本"), ERROR("恢复异常，请联系管理员");
        public final String label;
        Stage(String label) { this.label = label; }
    }
    public static final Type<Notice> TYPE = new Type<>(Identifier.fromNamespaceAndPath("pulsepatch", "notice_v1"));
    public static final StreamCodec<FriendlyByteBuf, Notice> CODEC = CustomPacketPayload.codec(Notice::write, Notice::read);
    @Override public Type<Notice> type() { return TYPE; }

    private void write(FriendlyByteBuf buf) {
        buf.writeEnum(stage);
        buf.writeLong(release.revision());
        if (release.revision() == 0) return;
        buf.writeUtf(release.title(), 48);
        buf.writeUtf(release.notes(), 240);
        buf.writeUtf(release.digest(), 64);
        buf.writeByteArray(release.signature());
    }

    private static Notice read(FriendlyByteBuf buf) {
        var stage = buf.readEnum(Stage.class);
        long revision = buf.readLong();
        return new Notice(stage, revision == 0 ? Release.EMPTY :
                new Release(revision, buf.readUtf(48), buf.readUtf(240), buf.readUtf(64), buf.readByteArray(64)));
    }
}
