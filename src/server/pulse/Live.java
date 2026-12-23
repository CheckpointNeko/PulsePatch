package pulse;

import java.util.*;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import static pulse.Store.*;
import static pulse.Bundle.check;
import static pulse.Notice.Stage.*;
import static pulse.PulseServer.LOG;

final class Live {
    final MinecraftServer server;
    private final Checks checks;
    private final Store store;
    private Ledger ledger;
    private Bundle active = Bundle.EMPTY;
    private boolean busy, damaged;

    Live(MinecraftServer server) throws Exception {
        this.server = server;
        checks = new Checks(server);
        store = new Store(FabricLoader.getInstance().getConfigDir().resolve("pulsepatch"),
                server.getWorldPath(LevelResource.ROOT).resolve("pulsepatch"));
        ledger = store.readLedger();
        active = store.load(ledger.active());
        check(active.rules().keySet().equals(ledger.active().baseline().keySet()), "规则快照不匹配");
        checks.preflight(active);
        if (!active.files().isEmpty()) {
            if (MemoryPack.forRepository(server.getPackRepository()) == null ||
                !server.getPackRepository().getSelectedIds().contains(MemoryPack.ID)) reload(active, selected());
            else checks.loaded(active);
        }
        var restore = new TreeMap<>(ledger.repair());
        restore.putAll(active.rules());
        checks.write(restore);
        LOG.info("PulsePatch ready | current={} high={} inbox={}", version(), ledger.high(), store.inbox);
    }

    void saved(boolean flush) {
        if (!flush || busy || damaged || ledger.repair().isEmpty()) return;
        try {
            var cleared = ledger.withRepair(Map.of());
            store.commit(cleared);
            ledger = cleared;
        } catch (Exception e) { LOG.error("PulsePatch could not clear recovery journal",e); }
    }

    String version() { return "v" + active.release().revision(); }
    String status() {
        return version() + "  " + active.release().title() + " | 历史最高 " + ledger.high() +
                " | 数据 " + active.files().size() + " 项 | 规则 " + active.rules() +
                " | " + (damaged ? "恢复异常，已锁定" : busy ? "正在更新" :
                ledger.previous() != null ? "可回滚一次" : "无回滚点");
    }
    void join(ServerPlayer p) {
        if (damaged) send(p,new Notice(ERROR,Release.EMPTY));
        else if (active != Bundle.EMPTY) send(p, new Notice(CURRENT,active.release()));
    }
    private void send(ServerPlayer player, Notice message) {
        try {
            if (ServerPlayNetworking.canSend(player,Notice.TYPE)) ServerPlayNetworking.send(player,message);
            else if (message.stage() != RELOAD && message.stage() != RULES) {
                Release r = message.release();
                player.sendSystemMessage(Component.literal("[热更新] " + message.stage().label + " | v" + r.revision() +
                        " " + r.title() + "  " + r.notes()));
            }
        } catch (RuntimeException e) { LOG.warn("PulsePatch notice skipped",e); }
    }
    private void announce(Notice.Stage stage, Bundle bundle) {
        var n = new Notice(stage,bundle.release());
        for (var p : List.copyOf(server.getPlayerList().getPlayers())) send(p,n);
    }

    int operation(CommandSourceStack src, String name, boolean preview) {
        if (busy || damaged) {
            src.sendFailure(Component.literal("[PulsePatch] " + (busy ? "更新中，请稍后再试" : "恢复异常，已锁定，请查看日志")));
            return 0;
        }
        busy = true;
        try {
            boolean undo = name == null;
            Candidate incoming = null;
            Bundle next;
            if (undo) {
                check(ledger.previous() != null, "没有可用的回滚点");
                next = store.load(ledger.previous());
            } else {
                incoming = store.candidate(name);
                next = incoming.bundle();
                check(next.release().revision() > ledger.high(), "版本号必须大于历史最高值 " + ledger.high());
            }
            checks.preflight(next);
            var meta = next.release();
            String detail = "v" + meta.revision() + " " + meta.title() + " | 数据 " + next.files().size() +
                    " 项 | 规则 " + next.rules() + " | SHA-256 " + meta.digest();
            if (preview) {
                src.sendSuccess(() -> Component.literal("[预检通过] " + detail + "\n" + meta.notes()),false);
            } else {
                LOG.info("PulsePatch {} by {} | {}", undo ? "rollback" : "apply",src.getTextName(), detail);
                transition(next, incoming);
                src.sendSuccess(() -> Component.literal("[PulsePatch] " + (undo ? "回滚成功 " : "发布成功 ") + version() +
                        " | 历史最高 " + ledger.high()),true);
            }
            return 1;
        } catch (Exception e) {
            LOG.warn("PulsePatch rejected request",e);
            String reason = Objects.toString(e.getMessage(),e.getClass().getSimpleName());
            src.sendFailure(Component.literal("[PulsePatch] " + reason.substring(0,Math.min(220,reason.length()))));
            return 0;
        } finally { busy = false; }
    }

    private List<String> selected() {
        return server.getPackRepository().getSelectedIds().stream().filter(s -> !MemoryPack.ID.equals(s)).toList();
    }

    private void reload(Bundle target, List<String> original) throws Exception {
        var repo = server.getPackRepository();
        MemoryPack.mount(repo,target);
        repo.reload();
        List<String> ids = new ArrayList<>(original);
        if (!target.files().isEmpty()) ids.add(MemoryPack.ID);
        for (String id : ids) check(repo.isAvailable(id), "数据包缺失 " + id);
        // 26.1.2 pumps the server event loop before returning the reload future on this thread.
        server.reloadResources(ids).join();
        checks.loaded(target);
    }

    private void transition(Bundle next, Candidate incoming) throws Exception {
        boolean undo = incoming == null;
        Map<String,String> before = new TreeMap<>(), after = new TreeMap<>(), baseline = new TreeMap<>();
        var old = ledger.active();
        // A release is a full snapshot. Return removed rules to their pre-management value.
        after.putAll(old.baseline());
        after.putAll(next.rules());
        for (String id : after.keySet()) before.put(id, checks.value(id));
        for (String id : next.rules().keySet()) baseline.put(id,old.baseline().getOrDefault(id,before.get(id)));
        Slot slot = undo ? ledger.previous() : new Slot(incoming.hash(),Map.copyOf(baseline));
        var recovery = new TreeMap<>(ledger.repair());
        recovery.putAll(before);
        var saved = ledger.withRepair(recovery);
        var committed = new TreeMap<>(ledger.repair());
        committed.putAll(after);
        Ledger result = new Ledger(Math.max(ledger.high(),next.release().revision()),slot,undo ? null : old,Map.copyOf(committed));
        var selection = selected();
        boolean changePack = !active.files().isEmpty() || !next.files().isEmpty();

        store.commit(saved);
        ledger = saved;
        if (!undo) store.archive(incoming);
        announce(RELOAD,next);
        try {
            if (changePack) reload(next,selection);
            announce(RULES,next);
            checks.write(after);
            store.commit(result);
            ledger = result;
            active = next;
        } catch (Exception failure) {
            try { if (changePack) reload(active,selection); }
            catch (Exception recover) { damaged = true; failure.addSuppressed(recover); }
            try { checks.write(before); }
            catch (Exception recover) { damaged = true; failure.addSuppressed(recover); }
            announce(damaged ? ERROR : FAILED,active);
            LOG.error("PulsePatch restored={} current={}", !damaged, version());
            throw failure;
        }
        LOG.info("PulsePatch committed {} high={}",version(),ledger.high());
        announce(undo ? UNDO : DONE,active);
    }
}
