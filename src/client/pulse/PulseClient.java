package pulse;

import java.nio.file.*;
import java.security.PublicKey;
import java.util.*;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.*;
import net.fabricmc.fabric.api.client.networking.v1.*;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.*;
import net.minecraft.client.gui.*;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.slf4j.*;
import static pulse.Notice.Stage.*;

public final class PulseClient implements ClientModInitializer {
    private static final Logger LOG = LoggerFactory.getLogger("PulsePatch");
    private static final int MINT = 0xFF70E5C2, BLUE = 0xFF8BC4FF, RED = 0xFFFF9987;
    private record Card(String label, String proof, String title, String notes, int color, int progress, long start) {}
    private final Deque<Card> history = new ArrayDeque<>();
    private Card current;
    private PublicKey pin;
    private boolean invalidPin;
    private long lastNotice;
    private int burst;

    @Override public void onInitializeClient() {
        var path = FabricLoader.getInstance().getConfigDir().resolve("pulsepatch/verify.der");
        if (!Files.notExists(path)) {
            try {
                pin = Release.verifier(path);
                LOG.info("PulsePatch trusted publisher {}",Release.hex(pin.getEncoded()));
            } catch (Exception e) {
                invalidPin = true;
                LOG.error("PulsePatch invalid verify.der, refusing release notices",e);
            }
        }
        PayloadTypeRegistry.clientboundPlay().register(Notice.TYPE, Notice.CODEC);
        new ModDownloads(pin).init();
        new LoginClient(pin).init();
        ClientPlayNetworking.registerGlobalReceiver(Notice.TYPE, (n,ctx) -> accept(n));
        ClientPlayConnectionEvents.DISCONNECT.register((handler,client) -> {
            current = null;
            history.clear();
            burst = 0;
        });
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("pulsepatch","update"),this::render);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher,registry) ->
            dispatcher.register(ClientCommands.literal("patchlog").executes(ctx -> {
                var out = ctx.getSource();
                if (history.isEmpty()) out.sendFeedback(Component.literal("本次连接还没有更新记录。"));
                for (var c : history) {
                    out.sendFeedback(Component.literal(c.label() + "  ·  " + c.proof()).withColor(c.color() & 0xFFFFFF));
                    out.sendFeedback(Component.literal(c.title() + "\n" + c.notes()));
                }
                return 1;
            })));
        LOG.info("PulsePatch client ready");
    }

    private void accept(Notice notice) {
        long now = System.nanoTime();
        if (now - lastNotice > 1_000_000_000L) { burst = 0; lastNotice = now; }
        if (++burst > 12) return;
        var r = notice.release();
        var stage = notice.stage();
        String proof = "服务器消息";
        boolean progress = stage == RELOAD || stage == RULES;
        int color = progress ? BLUE : stage == ERROR || stage == FAILED ? RED : MINT;
        try {
            if (r.revision() != 0) {
                r.validate();
                if (invalidPin || (pin != null && !r.verify(pin))) throw new SecurityException("Invalid publisher");
                proof = pin != null ? "公告已验签" : "公告未验签";
            }
            current = new Card(stage.label + "  /  v" + r.revision(),proof,r.title(),r.notes(),color,
                    stage == RELOAD ? 1 : stage == RULES ? 2 : 3,now);
            LOG.info("PulsePatch {} v{} verified={}",stage,r.revision(),pin != null && r.revision() != 0);
        } catch (Exception e) {
            current = new Card("公告已拦截","校验失败","无法验证发布者","请核对服主提供的公钥。",RED,3,now);
            progress = false;
        }
        if (!progress) {
            if (history.size() == 8) history.removeLast();
            history.addFirst(current);
        }
    }

    private void render(GuiGraphicsExtractor g, DeltaTracker tick) {
        Minecraft mc = Minecraft.getInstance();
        Card c = current;
        if (c == null || mc.options.hideGui || mc.player == null) return;
        long age = (System.nanoTime()-c.start()) / 1_000_000;
        if (age > (c.progress() == 3 ? 8800 : 30000)) { current = null; return; }
        Font font = mc.font;
        // Keep the vanilla recipe/advancement toast area on the right unobstructed.
        int w = Math.min(236, g.guiWidth()-16), x = 8;
        if (w < 152) return;
        int y = 9 - (int)(6 * Math.max(0.0,1.0-age/180.0));
        var lines = font.split(Component.literal(c.notes()),w-22);
        int count = Math.min(3,lines.size()), h = 60 + count*11, accent = c.color();
        g.fill(x+2,y+3,x+w+2,y+h+3,0x55000000);
        g.fill(x,y,x+w,y+h,0xF0101B28);
        g.fill(x,y,x+2,y+h,accent);
        g.fill(x+3,y,x+w,y+18,0xEA1B2C3F);
        int right = x+w-9-font.width(c.proof());
        g.text(font,font.plainSubstrByWidth(c.label(),right-x-14),x+10,y+5,accent,false);
        g.text(font,c.proof(),right,y+5,0xFFB9CBDA,false);
        g.text(font,font.plainSubstrByWidth(c.title(),w-22),x+10,y+24,0xFFF3F8FF,false);
        for (int i=0; i<count; i++) g.text(font,lines.get(i),x+10,y+37+i*11,0xFFCAD7E2,false);
        g.text(font,"/patchlog  查看记录",x+10,y+h-14,0xFFA6BFD1,false);
        for (int i=0;i<3;i++) {
            int left=x+w-54+i*16;
            g.fill(left,y+h-12,left+13,y+h-9,i<c.progress() ? accent : 0xFF3E5068);
        }
    }
}
