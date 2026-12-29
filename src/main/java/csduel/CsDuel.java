package csduel;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Mob;

import java.util.*;

public class CsDuel implements ModInitializer {
    private static final Map<UUID, Duel> DUELS = new HashMap<>();
    private static final Map<UUID, Mob> PENDING = new HashMap<>();
    /** True only while the mod itself kills the loser. */
    static boolean finishing;

    @Override
    public void onInitialize() {
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (finishing) return true;
            for (Duel d : DUELS.values()) if (d.involves(entity)) return false;
            if (source.getEntity() instanceof ServerPlayer p) {
                if (DUELS.containsKey(p.getUUID())) return false;
                if (entity instanceof Mob mob) {
                    PENDING.put(p.getUUID(), mob); // start next tick, not inside damage handling
                    return false;
                }
            }
            return true;
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            PENDING.forEach((id, mob) -> {
                ServerPlayer p = server.getPlayerList().getPlayer(id);
                if (p != null && mob.isAlive() && !DUELS.containsKey(id)
                        && DUELS.values().stream().noneMatch(d -> d.involves(mob))) {
                    int slot = 0;
                    Set<Integer> used = new HashSet<>();
                    DUELS.values().forEach(d -> used.add(d.slot));
                    while (used.contains(slot)) slot++;
                    DUELS.put(id, new Duel(p, mob, slot));
                }
            });
            PENDING.clear();
            DUELS.values().removeIf(d -> !d.tick());
        });

        UseItemCallback.EVENT.register((player, level, hand) -> {
            Duel d = DUELS.get(player.getUUID());
            if (d == null || level.isClientSide()) return InteractionResult.PASS;
            d.useItem(player.getItemInHand(hand));
            return InteractionResult.FAIL;
        });

        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, be) -> !DUELS.containsKey(player.getUUID()));

        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            Duel d = DUELS.remove(handler.getPlayer().getUUID());
            if (d != null) d.cleanup();
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            DUELS.values().forEach(Duel::cleanup);
            DUELS.clear();
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, access, env) -> dispatcher.register(
            Commands.literal("csbuy").then(Commands.argument("item", StringArgumentType.word()).executes(ctx -> {
                ServerPlayer p = ctx.getSource().getPlayerOrException();
                Duel d = DUELS.get(p.getUUID());
                if (d != null) d.buy(StringArgumentType.getString(ctx, "item"));
                return 1;
            }))));
    }
}
