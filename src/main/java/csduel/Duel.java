package csduel;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.BossEvent;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;

final class Duel {
    private static final Item[] GUN_ITEMS = {Items.FLINT, Items.IRON_INGOT, Items.BLAZE_ROD, Items.BREEZE_ROD};
    private static final String[] TAUNTS = {
        "Отличная стрельба. Стены оценили.", "Ты прицел вообще включал?",
        "Я думал, это разминка.", "Не переживай, кому-то надо быть вторым.",
        "Может, тебе вернуться к копанию земли?"};

    final int slot;
    private final ServerPlayer player;
    private final Mob target;
    private final boolean targetHadNoAi;
    private final ServerLevel home, arena;
    private final Vec3 homePos;
    private final float homeYaw, homePitch;
    private final List<ItemStack> stash = new ArrayList<>();
    private final ServerBossEvent bar;
    private final Random random = new Random();
    private final BlockPos origin;
    private Mob bot;

    private int round, playerWins, botWins, timer, money = 800, map;
    private boolean buying, closed, grenade;
    private int playerHp, playerArmor, botHp;
    private int gunReady, botCooldown, seenTicks, strafeDir = 1;
    private Rules.Gun gun = Rules.Gun.PISTOL;

    Duel(ServerPlayer player, Mob target, int slot) {
        this.player = player;
        this.target = target;
        this.slot = slot;
        home = player.level();
        arena = home.getServer().overworld();
        homePos = player.position();
        homeYaw = player.getYRot();
        homePitch = player.getXRot();
        origin = new BlockPos(100_000 + slot * 64, 200, 100_000);
        map = random.nextInt(Maps.LAYOUTS.length);
        targetHadNoAi = target.isNoAi();
        target.setNoAi(true);
        var inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) stash.add(inv.getItem(i).copy());
        bar = new ServerBossEvent(Component.literal("CsDuel"), BossEvent.BossBarColor.BLUE, BossEvent.BossBarOverlay.PROGRESS);
        bar.addPlayer(player);
        nextRound();
    }

    boolean involves(Entity e) {
        return e == player || e == target || e == bot;
    }

    private void nextRound() {
        round++;
        buying = true;
        timer = Rules.BUY_TICKS;
        playerHp = botHp = 100;
        gunReady = botCooldown = seenTicks = 0;
        build(Maps.LAYOUTS[map]);
        if (bot != null) bot.discard();
        bot = (Mob) EntityType.HUSK.create(arena, EntitySpawnReason.TRIGGERED);
        bot.setNoAi(true);
        bot.setBaby(false);
        bot.setPersistenceRequired();
        Vec3 spawn = spawn('B');
        bot.setPos(spawn.x, spawn.y, spawn.z);
        bot.setCustomName(Component.literal("§c" + target.getDisplayName().getString()));
        bot.setCustomNameVisible(true);
        bot.setItemSlot(EquipmentSlot.HEAD, dyed(Items.LEATHER_HELMET, 0xB02E26));
        bot.setItemSlot(EquipmentSlot.CHEST, dyed(Items.LEATHER_CHESTPLATE, 0xB02E26));
        bot.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BLAZE_ROD));
        arena.addFreshEntity(bot);
        Vec3 p = spawn('P');
        player.teleportTo(arena, p.x, p.y, p.z, Set.of(), 0f, 0f, false);
        giveLoadout();
        title("Раунд " + round + " — " + Maps.NAMES[map]);
        shop();
        sound(SoundEvents.FIREWORK_ROCKET_BLAST, player.position(), 1f, 0.6f);
    }

    private static ItemStack dyed(Item item, int color) {
        ItemStack s = new ItemStack(item);
        s.set(DataComponents.DYED_COLOR, new DyedItemColor(color));
        return s;
    }

    private void giveLoadout() {
        var inv = player.getInventory();
        inv.clearContent();
        ItemStack s = new ItemStack(GUN_ITEMS[gun.ordinal()]);
        s.set(DataComponents.CUSTOM_NAME, Component.literal(gun.title + " (ПКМ — огонь)"));
        inv.setItem(0, s);
        if (grenade) {
            ItemStack g = new ItemStack(Items.FIREWORK_STAR);
            g.set(DataComponents.CUSTOM_NAME, Component.literal("Осколочная граната"));
            inv.setItem(1, g);
        }
        player.setItemSlot(EquipmentSlot.CHEST, dyed(Items.LEATHER_CHESTPLATE, 0x3C44AA));
    }

    private void shop() {
        var line = Component.literal("§eМагазин ($" + money + "): ");
        for (Rules.Gun g : Rules.Gun.values())
            if (g.price > 0) line.append(button(g.title + " $" + g.price, g.name().toLowerCase(Locale.ROOT)));
        line.append(button("Броня $650", "armor")).append(button("Граната $300", "grenade"));
        player.sendSystemMessage(line);
        player.sendSystemMessage(Component.literal("§7Открой чат и нажми на покупку."));
    }

    private static Component button(String text, String id) {
        return Component.literal("§a[" + text + "] ")
            .withStyle(s -> s.withClickEvent(new ClickEvent.RunCommand("/csbuy " + id)));
    }

    void buy(String item) {
        if (!buying) return;
        if (item.equals("armor")) {
            if (playerArmor < 100 && spend(650)) playerArmor = 100;
        } else if (item.equals("grenade")) {
            if (!grenade && spend(300)) grenade = true;
        } else {
            for (Rules.Gun g : Rules.Gun.values())
                if (g.name().equalsIgnoreCase(item) && g != gun && spend(g.price)) gun = g;
        }
        giveLoadout();
    }

    private boolean spend(int price) {
        if (money < price) {
            player.sendSystemMessage(Component.literal("§cНе хватает денег"));
            return false;
        }
        money -= price;
        return true;
    }

    void useItem(ItemStack held) {
        if (buying || closed || gunReady > 0) return;
        if (held.is(Items.FIREWORK_STAR) && grenade) {
            grenade = false;
            held.setCount(0);
            gunReady = 20;
            Vec3 eye = player.getEyePosition();
            HitResult hit = arena.clip(new ClipContext(eye, eye.add(player.getLookAngle().scale(14)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            Vec3 at = hit.getLocation();
            arena.sendParticles(ParticleTypes.EXPLOSION, at.x, at.y, at.z, 3, 0.5, 0.5, 0.5, 0);
            sound(SoundEvents.GENERIC_EXPLODE.value(), at, 1.5f, 1f);
            double d = at.distanceTo(bot.position().add(0, 1, 0));
            if (d < 5) botHp -= (int) (90 * (1 - d / 5));
        } else if (held.is(GUN_ITEMS[gun.ordinal()])) {
            gunReady = gun.delay;
            Vec3 eye = player.getEyePosition();
            Vec3 dir = player.getLookAngle().add(random.nextGaussian() * gun.spread,
                random.nextGaussian() * gun.spread, random.nextGaussian() * gun.spread).normalize();
            Vec3 end = trace(eye, eye.add(dir.scale(48)), player);
            Optional<Vec3> hit = bot.getBoundingBox().inflate(0.1).clip(eye, end);
            tracer(eye, hit.orElse(end));
            sound(SoundEvents.CROSSBOW_SHOOT, eye, 1f, gun == Rules.Gun.SNIPER ? 0.6f : 1.5f);
            if (hit.isPresent()) {
                boolean head = hit.get().y > bot.getY() + 1.45;
                botHp -= head ? gun.damage * 3 : gun.damage;
                if (head) sound(SoundEvents.ARROW_HIT_PLAYER, player.position(), 1f, 1f);
            }
        }
    }

    /** Returns false when the duel is over. */
    boolean tick() {
        if (!player.isAlive() || !target.isAlive() || player.level() != arena) {
            cleanup();
            return false;
        }
        if (gunReady > 0) gunReady--;
        timer--;
        if (buying) {
            Vec3 p = spawn('P');
            if (player.position().distanceToSqr(p) > 1)
                player.teleportTo(arena, p.x, p.y, p.z, Set.of(), player.getYRot(), player.getXRot(), false);
            if (timer <= 0) {
                buying = false;
                timer = Rules.ROUND_TICKS;
                title("§aВ бой!");
            }
        } else {
            think();
            if (botHp <= 0) return endRound(true);
            if (playerHp <= 0) return endRound(false);
            if (timer <= 0) return endRound(playerHp > botHp);
        }
        bar.setName(Component.literal("§9" + player.getName().getString() + " " + playerWins + " : "
            + botWins + " §c" + target.getDisplayName().getString()));
        bar.setProgress(Math.max(0f, Math.min(1f, botHp / 100f)));
        player.displayClientMessage(Component.literal("§a❤ " + Math.max(0, playerHp) + "   §b🛡 " + playerArmor
            + "   §e$" + money + "   §f" + (buying ? "Закупка " : "") + (timer / 20) + "с"), true);
        return true;
    }

    private void think() {
        double skill = Rules.skill(target.getMaxHealth());
        Vec3 eye = bot.getEyePosition(), aim = player.getEyePosition().subtract(0, 0.4, 0);
        double dist = eye.distanceTo(aim);
        boolean los = trace(eye, aim, bot).distanceToSqr(aim) < 0.01;
        seenTicks = los ? seenTicks + 1 : 0;
        float[] out = Brain.think(new float[] {(float) dist / 25f, los ? 1 : 0, botHp / 100f, playerHp / 100f, botCooldown / 10f});

        Vec3 to = player.position().subtract(bot.position());
        Vec3 forward = new Vec3(to.x, 0, to.z).normalize();
        if (random.nextInt(25) == 0) strafeDir = -strafeDir;
        Vec3 side = new Vec3(-forward.z, 0, forward.x).scale(strafeDir);
        double speed = 0.07 + 0.11 * skill;
        double f = los ? out[0] : 1; // no line of sight: close in
        double s = los ? Math.abs(out[1]) : 0.3;
        if (!move(forward.scale(f * speed).add(side.scale(s * speed)))) {
            strafeDir = -strafeDir;
            move(side.scale(-speed));
        }
        float yaw = (float) Math.toDegrees(Math.atan2(-to.x, to.z));
        bot.setYRot(yaw);
        bot.setYHeadRot(yaw);
        bot.setYBodyRot(yaw);
        bot.setXRot((float) -Math.toDegrees(Math.atan2(aim.y - eye.y, Math.hypot(to.x, to.z))));

        if (botCooldown > 0) botCooldown--;
        int reaction = (int) (16 - 12 * skill);
        if (los && seenTicks > reaction && botCooldown == 0 && out[2] > 0) {
            botCooldown = (int) (16 - 9 * skill);
            sound(SoundEvents.CROSSBOW_SHOOT, eye, 1f, 1.2f);
            double chance = (0.2 + 0.55 * skill) * Math.max(0.35, 1 - dist / 40);
            boolean hit = random.nextDouble() < chance;
            tracer(eye, hit ? aim : aim.add(random.nextGaussian(), random.nextGaussian() * 0.5, random.nextGaussian()));
            if (hit) {
                int damage = (int) (12 + 14 * skill);
                int absorbed = Math.min(playerArmor, damage / 2);
                playerArmor -= absorbed;
                playerHp -= damage - absorbed;
                sound(SoundEvents.PLAYER_HURT, player.position(), 1f, 1f);
            }
        }
    }

    private boolean move(Vec3 step) {
        AABB box = bot.getBoundingBox().move(step);
        if (!arena.noCollision(bot, box)) return false;
        bot.setPos(bot.getX() + step.x, bot.getY(), bot.getZ() + step.z);
        return true;
    }

    private boolean endRound(boolean won) {
        if (won) playerWins++; else botWins++;
        money += won ? 3250 : 1900;
        if (!won) { gun = Rules.Gun.PISTOL; playerArmor = 0; grenade = false; }
        if (playerWins < Rules.WINS && botWins < Rules.WINS) {
            map = (map + 1) % Maps.LAYOUTS.length;
            nextRound();
            return true;
        }
        boolean victory = playerWins >= Rules.WINS;
        String name = target.getDisplayName().getString();
        cleanup();
        title(victory ? "§9Победа!" : "§cПоражение");
        if (victory) {
            CsDuel.finishing = true;
            try {
                target.invulnerableTime = 0;
                target.hurtServer(home, home.damageSources().playerAttack(player), Float.MAX_VALUE);
                if (target.isAlive()) target.kill(home);
            } finally {
                CsDuel.finishing = false;
            }
        } else {
            player.sendSystemMessage(Component.literal("§c<" + name + "> §f" + TAUNTS[random.nextInt(TAUNTS.length)]));
        }
        return false;
    }

    /** Restores the player and removes the arena. Safe to call once or twice. */
    void cleanup() {
        if (closed) return;
        closed = true;
        bar.removeAllPlayers();
        if (bot != null) bot.discard();
        target.setNoAi(targetHadNoAi);
        var inv = player.getInventory();
        inv.clearContent();
        for (int i = 0; i < stash.size(); i++) inv.setItem(i, stash.get(i));
        player.teleportTo(home, homePos.x, homePos.y, homePos.z, Set.of(), homeYaw, homePitch, false);
        String[] m = Maps.LAYOUTS[map];
        for (int z = 0; z < m.length; z++)
            for (int x = 0; x < m[z].length(); x++)
                for (int y = 3; y >= 0; y--) arena.setBlockAndUpdate(origin.offset(x, y, z), Blocks.AIR.defaultBlockState());
    }

    private void build(String[] m) {
        for (int z = 0; z < m.length; z++)
            for (int x = 0; x < m[z].length(); x++) {
                char c = m[z].charAt(x);
                arena.setBlockAndUpdate(origin.offset(x, 0, z), Blocks.SMOOTH_STONE.defaultBlockState());
                int height = c == '#' ? 3 : c == 'C' ? 2 : c == 'c' ? 1 : 0;
                BlockState block = c == '#' ? Blocks.STONE_BRICKS.defaultBlockState() : Blocks.BARREL.defaultBlockState();
                for (int y = 1; y <= 3; y++)
                    arena.setBlockAndUpdate(origin.offset(x, y, z), y <= height ? block : Blocks.AIR.defaultBlockState());
            }
    }

    private Vec3 spawn(char mark) {
        String[] m = Maps.LAYOUTS[map];
        for (int z = 0; z < m.length; z++) {
            int x = m[z].indexOf(mark);
            if (x >= 0) return new Vec3(origin.getX() + x + 0.5, origin.getY() + 1, origin.getZ() + z + 0.5);
        }
        throw new IllegalStateException("No spawn " + mark);
    }

    private Vec3 trace(Vec3 from, Vec3 to, Entity who) {
        return arena.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, who)).getLocation();
    }

    private void tracer(Vec3 from, Vec3 to) {
        Vec3 d = to.subtract(from);
        for (double t = 0.1; t < 1; t += 0.1) {
            Vec3 p = from.add(d.scale(t));
            arena.sendParticles(ParticleTypes.CRIT, p.x, p.y, p.z, 1, 0, 0, 0, 0);
        }
    }

    private void sound(SoundEvent sound, Vec3 at, float volume, float pitch) {
        arena.playSound(null, at.x, at.y, at.z, sound, SoundSource.PLAYERS, volume, pitch);
    }

    private void title(String text) {
        player.connection.send(new ClientboundSetTitleTextPacket(Component.literal(text)));
    }
}
