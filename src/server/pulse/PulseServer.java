package pulse;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.*;
import net.minecraft.network.chat.Component;
import java.nio.file.*;
import java.util.Arrays;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.packs.repository.PackRepository;
import org.slf4j.*;
import static net.minecraft.commands.Commands.*;

public final class PulseServer implements DedicatedServerModInitializer {
    static final Logger LOG = LoggerFactory.getLogger("PulsePatch");
    private Live live;
    private static boolean recoveryMode() {
        return Boolean.getBoolean("pulsepatch.disabled") ||
                Arrays.asList(FabricLoader.getInstance().getLaunchArguments(false)).contains("--safeMode");
    }
    public static void prepare(Path world, PackRepository repo) {
        Path root = world.resolve("pulsepatch");
        if (recoveryMode() || Files.notExists(root.resolve("ledger.bin"))) return;
        try {
            Store store = new Store(FabricLoader.getInstance().getConfigDir().resolve("pulsepatch"), root);
            MemoryPack.mount(repo, store.load(store.readLedger().active()));
        } catch (Exception e) {
            throw new IllegalStateException("PulsePatch 无法验证归档。请恢复备份或使用 -Dpulsepatch.disabled=true 维护",e);
        }
    }
    @Override public void onInitializeServer() {
        PayloadTypeRegistry.clientboundPlay().register(Notice.TYPE,Notice.CODEC);
        if (recoveryMode()) { LOG.warn("PulsePatch disabled for recovery"); return; }
        var mods = new ModService();
        mods.init();
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            try { live = new Live(server); }
            catch (Exception e) { throw new IllegalStateException("PulsePatch 恢复失败，请检查密钥、状态和补丁归档",e); }
        });
        ServerLifecycleEvents.AFTER_SAVE.register((server,flush,force) -> { if (live != null) live.saved(flush); });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> { live = null; MemoryPack.mount(null,Bundle.EMPTY); });
        ServerPlayConnectionEvents.JOIN.register((listener,sender,server) -> {
            if (live != null) live.join(listener.player);
        });
        CommandRegistrationCallback.EVENT.register((dispatcher,registry,environment) -> {
            var root = literal("hotpatch").requires(hasPermission(LEVEL_OWNERS));
            root.then(literal("mods").executes(ctx -> {
                try {
                    String report=mods.refresh(ctx.getSource().getServer());
                    ctx.getSource().sendSuccess(() -> Component.literal(report),false);
                    return 1;
                } catch (Exception e) {
                    ctx.getSource().sendFailure(Component.literal("清单刷新失败，仍保留原清单 | "+e.getMessage()));
                    return 0;
                }
            }));
            root.then(literal("status").executes(ctx -> {
                ctx.getSource().sendSuccess(() -> Component.literal("[PulsePatch] " + (live == null ? "尚未就绪" : live.status())+" | "+LoginHost.upload.status()),false);
                return 1;
            }));
            for (String mode : new String[]{"check","apply"}) {
                root.then(literal(mode).then(argument("name",StringArgumentType.word()).executes(ctx ->
                    live == null ? 0 : live.operation(ctx.getSource(),StringArgumentType.getString(ctx,"name"),mode.equals("check")))));
            }
            root.then(literal("rollback").executes(ctx -> live == null ? 0 : live.operation(ctx.getSource(),null,false)));
            dispatcher.register(root);
        });
    }
}
