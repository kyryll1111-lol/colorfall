package ru.colorfall;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextColor;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Весь игровой цикл (20 секунд = 400 тиков):
 *   0–2 c   крутится цвет
 *   2–7 c   5 секунд, чтобы встать на блок нужного цвета
 *   7 c     блоки вокруг каждого игрока исчезают (кроме нужного цвета)
 *   12 c    через 5 секунд всё возвращается, выжившие падальщики возвращаются на своё место
 *   20 c    новый цвет
 */
final class Game {
	private enum Phase { WAIT, ROLL, COUNTDOWN, REMOVING, RESTORING, REST }

	private record Participant(UUID id, ResourceKey<Level> dimension, double x, double y, double z, float yRot, float xRot) {}

	private static final int START_DELAY = 200;
	private static final int ROLL_TICKS = 40;
	private static final int COUNTDOWN_TICKS = 100;
	private static final int GONE_TICKS = 100;
	private static final int CYCLE_TICKS = 400;

	private static final int EXAMINE_PER_TICK = 150_000;
	private static final int REMOVE_PER_TICK = 10_000;
	private static final int RESTORE_PER_TICK = 12_000;

	private boolean enabled = true;
	private Phase phase = Phase.WAIT;
	private int timer = START_DELAY;
	private int cycleTicks;
	private int sinceRemoval;
	private int regionIndex;

	private GameColor color;
	private GameColor lastColor;

	private final List<Region> regions = new ArrayList<>();
	private final List<Participant> participants = new ArrayList<>();
	private final Set<UUID> died = new HashSet<>();
	private final Set<UUID> held = new HashSet<>();

	// ------------------------------------------------------------------ управление

	boolean isEnabled() {
		return enabled;
	}

	void start() {
		enabled = true;
		phase = Phase.WAIT;
		timer = 40;
	}

	void stop(MinecraftServer server) {
		forceFinish(server);
		enabled = false;
	}

	String status() {
		if (!enabled) {
			return "выключено";
		}
		return "включено, фаза: " + phase + (color != null ? ", цвет: " + color.title : "");
	}

	void onDeath(UUID id) {
		died.add(id);
	}

	void onDisconnect(ServerPlayer player) {
		if (held.remove(player.getUUID())) {
			player.setNoGravity(false);
		}
	}

	/** Немедленно вернуть всё как было (остановка сервера, команда stop). */
	void forceFinish(MinecraftServer server) {
		for (Region region : regions) {
			region.restoreAll();
		}
		regions.clear();
		participants.clear();
		releaseHolds(server);
		phase = Phase.WAIT;
		timer = START_DELAY;
		cycleTicks = 0;
	}

	// ------------------------------------------------------------------ тик

	void tick(MinecraftServer server) {
		if (!enabled) {
			return;
		}
		switch (phase) {
			case WAIT -> {
				if (!server.getPlayerList().getPlayers().isEmpty() && --timer <= 0) {
					beginRoll();
				}
			}
			case ROLL -> {
				cycleTicks++;
				if (cycleTicks % 4 == 0) {
					GameColor shown = GameColor.values()[ThreadLocalRandom.current().nextInt(GameColor.values().length)];
					broadcastActionBar(server, Component.literal("Крутим цвет...  ").append(colored(shown, shown.title)));
				}
				if (cycleTicks >= ROLL_TICKS) {
					pickColor(server);
					phase = Phase.COUNTDOWN;
				}
			}
			case COUNTDOWN -> {
				cycleTicks++;
				int left = ROLL_TICKS + COUNTDOWN_TICKS - cycleTicks;
				if (left > 0 && left % 20 == 0) {
					broadcastActionBar(server, Component.literal("Встань на блок: ")
						.append(colored(color, color.title))
						.append(Component.literal("  —  " + (left / 20) + " с")));
				}
				if (left <= 0) {
					startRemoval(server);
				}
			}
			case REMOVING -> {
				cycleTicks++;
				sinceRemoval++;
				boolean removed = stepRemoval();
				if (removed && sinceRemoval >= GONE_TICKS) {
					startRestore(server);
				}
			}
			case RESTORING -> {
				cycleTicks++;
				keepHeld(server);
				if (stepRestore()) {
					finishRestore(server);
				}
			}
			case REST -> {
				cycleTicks++;
				if (cycleTicks >= CYCLE_TICKS) {
					beginRoll();
				}
			}
		}
	}

	// ------------------------------------------------------------------ фазы

	private void beginRoll() {
		cycleTicks = 0;
		phase = Phase.ROLL;
	}

	private void pickColor(MinecraftServer server) {
		GameColor[] all = GameColor.values();
		GameColor next;
		do {
			next = all[ThreadLocalRandom.current().nextInt(all.length)];
		} while (next == lastColor);
		color = next;
		lastColor = next;

		Component title = colored(color, color.title.toUpperCase());
		Component subtitle = Component.literal("Встань на блок этого цвета! 5 секунд");
		Component chat = Component.literal("Выпал цвет: ")
			.append(colored(color, color.title))
			.append(Component.literal(" (" + color.hint() + ")"));
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			p.connection.send(new ClientboundSetTitlesAnimationPacket(5, 50, 10));
			p.connection.send(new ClientboundSetSubtitleTextPacket(subtitle));
			p.connection.send(new ClientboundSetTitleTextPacket(title));
			p.sendSystemMessage(chat);
		}
	}

	private void startRemoval(MinecraftServer server) {
		died.clear();
		participants.clear();
		regions.clear();
		regionIndex = 0;
		sinceRemoval = 0;

		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			if (p.isSpectator()) {
				continue;
			}
			ServerLevel level = (ServerLevel) p.level();
			participants.add(new Participant(p.getUUID(), level.dimension(),
				p.getX(), p.getY(), p.getZ(), p.getYRot(), p.getXRot()));
			regions.add(new Region(level, Mth.floor(p.getX()), Mth.floor(p.getZ())));
		}
		phase = Phase.REMOVING;
		broadcastActionBar(server, Component.literal("Блоки исчезли! Вернутся через 5 секунд"));
	}

	/** true — все области очищены. */
	private boolean stepRemoval() {
		int[] budget = {EXAMINE_PER_TICK, REMOVE_PER_TICK};
		while (regionIndex < regions.size()) {
			if (!regions.get(regionIndex).removeStep(color, budget)) {
				return false;
			}
			regionIndex++;
		}
		return true;
	}

	private void startRestore(MinecraftServer server) {
		regionIndex = 0;
		for (Participant part : participants) {
			ServerPlayer p = server.getPlayerList().getPlayer(part.id());
			if (p == null || !p.isAlive() || died.contains(part.id())) {
				continue;
			}
			if (p.isSpectator() || p.isCreative()) {
				continue;
			}
			ServerLevel level = (ServerLevel) p.level();
			if (!level.dimension().equals(part.dimension())) {
				continue;
			}
			if (standsOnColor(p, level) || !inAnyRegion(p, level)) {
				continue;
			}
			// Выжил, но упал — вернуть на то место, где стоял, и подержать в воздухе,
			// пока блоки не вернутся (иначе он снова упадёт или застрянет в блоках).
			p.connection.teleport(part.x(), part.y(), part.z(), part.yRot(), part.xRot());
			p.setDeltaMovement(Vec3.ZERO);
			p.hurtMarked = true;
			p.fallDistance = 0;
			p.setNoGravity(true);
			held.add(part.id());
		}
		phase = Phase.RESTORING;
	}

	private boolean stepRestore() {
		int[] budget = {RESTORE_PER_TICK};
		while (regionIndex < regions.size()) {
			if (!regions.get(regionIndex).restoreStep(budget)) {
				return false;
			}
			regionIndex++;
		}
		return true;
	}

	private void finishRestore(MinecraftServer server) {
		regions.clear();
		participants.clear();
		releaseHolds(server);
		phase = Phase.REST;
		broadcastActionBar(server, Component.literal("Блоки вернулись!"));
	}

	// ------------------------------------------------------------------ вспомогательное

	private void keepHeld(MinecraftServer server) {
		for (UUID id : held) {
			ServerPlayer p = server.getPlayerList().getPlayer(id);
			if (p != null) {
				p.setDeltaMovement(Vec3.ZERO);
				p.fallDistance = 0;
			}
		}
	}

	private void releaseHolds(MinecraftServer server) {
		for (UUID id : held) {
			ServerPlayer p = server.getPlayerList().getPlayer(id);
			if (p != null) {
				p.setNoGravity(false);
				p.fallDistance = 0;
			}
		}
		held.clear();
	}

	private boolean inAnyRegion(ServerPlayer p, ServerLevel level) {
		for (Region region : regions) {
			if (region.level == level && region.contains(p.getX(), p.getZ(), 2.0)) {
				return true;
			}
		}
		return false;
	}

	/** Стоит ли игрок на блоке выпавшего цвета (проверяем углы хитбокса). */
	private boolean standsOnColor(ServerPlayer p, ServerLevel level) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		double[] offsets = {-0.3, 0.0, 0.3};
		double[] heights = {-0.2, 0.0};
		for (double ox : offsets) {
			for (double oz : offsets) {
				for (double oy : heights) {
					pos.set(Mth.floor(p.getX() + ox), Mth.floor(p.getY() + oy), Mth.floor(p.getZ() + oz));
					if (color.matches(level.getBlockState(pos).getBlock())) {
						return true;
					}
				}
			}
		}
		return false;
	}

	private static MutableComponent colored(GameColor c, String text) {
		return Component.literal(text).withStyle(s -> s.withColor(TextColor.fromRgb(c.rgb)).withBold(true));
	}

	private static void broadcastActionBar(MinecraftServer server, Component message) {
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			p.displayClientMessage(message, true);
		}
	}
}
