package pulse;

import com.google.gson.*;
import com.google.gson.stream.JsonReader;
import com.mojang.brigadier.StringReader;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;
import net.minecraft.commands.Commands;
import net.minecraft.commands.functions.CommandFunction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.gamerules.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static pulse.Bundle.check;

final class Checks {
    private final MinecraftServer server;
    private final GameRules rules;
    private final Map<String,GameRule<?>> known = new HashMap<>();

    Checks(MinecraftServer server) {
        this.server = server;
        rules = server.overworld().getGameRules();
        rules.availableRules().forEach(r -> known.put(r.id(),r));
    }
    private GameRule<?> rule(String id) {
        var r = known.get(id);
        if (r == null) throw new IllegalArgumentException("不存在的规则 " + id);
        return r;
    }
    String value(String id) { return rules.getAsString(rule(id)); }

    private <T> T parse(GameRule<T> r, String value) throws Exception {
        StringReader input = new StringReader(value);
        T result = r.argument().parse(input);
        check(!input.canRead() && r.serialize(result).equals(value), "规则值无效 " + r.id());
        return result;
    }
    private <T> void set(GameRule<T> r, String value) throws Exception {
        rules.set(r, parse(r, value), server);
        check(value(r.id()).equals(value), "规则写入失败 " + r.id());
    }
    void write(Map<String,String> values) throws Exception {
        for (var e : values.entrySet()) parse(rule(e.getKey()), e.getValue());
        for (var e : values.entrySet()) set(rule(e.getKey()), e.getValue());
    }

    private static Identifier id(String[] parts) {
        return Identifier.fromNamespaceAndPath(parts[1], parts[3].substring(0,parts[3].lastIndexOf('.')));
    }

    void preflight(Bundle bundle) throws Exception {
        for (var e : bundle.rules().entrySet()) parse(rule(e.getKey()), e.getValue());
        for (var e : bundle.files().entrySet()) {
            String[] parts = e.getKey().split("/",4);
            String text = UTF_8.newDecoder().decode(ByteBuffer.wrap(e.getValue())).toString();
            try {
                if (parts[2].equals("function")) {
                    CommandFunction.fromLines(id(parts), server.getFunctions().getDispatcher(),
                        Commands.createCompilationContext(server.getFunctionCompilationPermissions()), text.lines().toList());
                } else {
                    JsonReader reader = new JsonReader(new java.io.StringReader(text));
                    reader.setStrictness(Strictness.STRICT);
                    reader.setNestingLimit(96);
                    JsonElement data = JsonParser.parseReader(reader);
                    check(!data.isJsonNull() && reader.peek() == com.google.gson.stream.JsonToken.END_DOCUMENT, "JSON 无效");
                    if (parts[2].equals("tags")) {
                        check(parts[3].matches("(function|item|block|entity_type|fluid|game_event)/.+\\.json"), "不支持此类标签");
                        check(data.getAsJsonObject().getAsJsonArray("values") != null, "缺少标签 values");
                    }
                }
            } catch (Exception ex) {
                throw new IOException("预检失败 " + e.getKey() + " | " + ex.getMessage(), ex);
            }
        }
    }

    // Vanilla logs some decode errors without failing the reload future.
    void loaded(Bundle bundle) throws Exception {
        var lookup = server.reloadableRegistries().lookup();
        for (var name : bundle.files().keySet()) {
            String[] p = name.split("/",4);
            var raw = Identifier.fromNamespaceAndPath(p[1], p[2] + "/" + p[3]);
            var resource = server.getResourceManager().getResourceOrThrow(raw);
            check(resource.sourcePackId().equals(MemoryPack.ID), "资源被其他数据包覆盖 " + name);
            Identifier id = id(p);
            boolean found = switch (p[2]) {
                case "function" -> server.getFunctions().get(id).isPresent();
                case "recipe" -> server.getRecipeManager().byKey(ResourceKey.create(Registries.RECIPE,id)).isPresent();
                case "advancement" -> server.getAdvancements().get(id) != null;
                case "loot_table" -> lookup.get(ResourceKey.create(Registries.LOOT_TABLE,id)).isPresent();
                case "predicate" -> lookup.get(ResourceKey.create(Registries.PREDICATE,id)).isPresent();
                case "item_modifier" -> lookup.get(ResourceKey.create(Registries.ITEM_MODIFIER,id)).isPresent();
                case "tags" -> tag(id);
                default -> false;
            };
            check(found, "游戏未成功注册 " + name);
        }
    }
    private boolean tag(Identifier full) {
        String[] path = full.getPath().split("/",2);
        Identifier id = Identifier.fromNamespaceAndPath(full.getNamespace(), path[1]);
        var regs = server.registryAccess();
        return switch (path[0]) {
            case "function" -> {
                boolean found = false;
                for (var name : server.getFunctions().getTagNames()) if (name.equals(id)) { found = true; break; }
                yield found;
            }
            case "item" -> regs.get(TagKey.create(Registries.ITEM,id)).isPresent();
            case "block" -> regs.get(TagKey.create(Registries.BLOCK,id)).isPresent();
            case "entity_type" -> regs.get(TagKey.create(Registries.ENTITY_TYPE,id)).isPresent();
            case "fluid" -> regs.get(TagKey.create(Registries.FLUID,id)).isPresent();
            case "game_event" -> regs.get(TagKey.create(Registries.GAME_EVENT,id)).isPresent();
            default -> false;
        };
    }
}
