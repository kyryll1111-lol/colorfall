package ru.colorfall;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ColorFall implements ModInitializer {
	public static final String MOD_ID = "colorfall";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	private final Game game = new Game();

	@Override
	public void onInitialize() {
		ServerLifecycleEvents.SERVER_STARTED.register(server -> GameColor.init());
		ServerTickEvents.END_SERVER_TICK.register(game::tick);

		// Если сервер выключают посреди раунда — сразу вернуть все блоки.
		ServerLifecycleEvents.SERVER_STOPPING.register(game::forceFinish);

		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (entity instanceof ServerPlayer player) {
				game.onDeath(player.getUUID());
			}
		});
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> game.onDisconnect(handler.player));

		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
			dispatcher.register(Commands.literal("colorfall")
				.requires(src -> src.hasPermission(2))
				.then(Commands.literal("start").executes(ctx -> {
					game.start();
					ctx.getSource().sendSuccess(() -> Component.literal("Color Fall запущен"), true);
					return 1;
				}))
				.then(Commands.literal("stop").executes(ctx -> {
					game.stop(ctx.getSource().getServer());
					ctx.getSource().sendSuccess(() -> Component.literal("Color Fall остановлен, блоки возвращены"), true);
					return 1;
				}))
				.then(Commands.literal("status").executes(ctx -> {
					ctx.getSource().sendSuccess(() -> Component.literal("Color Fall: " + game.status()), false);
					return 1;
				}))));

		LOGGER.info("Color Fall loaded");
	}
}
