package dev.lyricscord;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

public final class LyricscordClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        Config.get();
        SonoraService.start();
        registerHud();
        registerCommands();
    }

    // All Minecraft rendering calls are isolated here.
    private static void registerHud() {
        HudElementRegistry.attachElementBefore(
                VanillaHudElements.CHAT,
                Identifier.fromNamespaceAndPath("lyricscord", "now_playing"),
                (graphics, deltaTracker) -> {
                    Minecraft mc = Minecraft.getInstance();
                    Hud.draw(new Hud.Canvas() {
                        @Override public int screenWidth() { return mc.getWindow().getGuiScaledWidth(); }
                        @Override public int textWidth(String s) { return mc.font.width(s); }
                        @Override public void fill(int x1, int y1, int x2, int y2, int argb) { graphics.fill(x1, y1, x2, y2, argb); }
                        @Override public void text(String s, int x, int y, int argb) { graphics.text(mc.font, s, x, y, argb, true); }
                    });
                });
    }

    private static void registerCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            LiteralArgumentBuilder<FabricClientCommandSource> root = LiteralArgumentBuilder.literal("lyricscord");

            for (String action : new String[]{"play", "pause", "next", "prev"}) {
                root.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal(action).executes(ctx -> {
                    SonoraService.control(action);
                    return 1;
                }));
            }
            root.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("playpause").executes(ctx -> {
                SonoraService.control("toggle");
                return 1;
            }));

            root.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("toggle").executes(ctx -> {
                Config c = Config.get();
                c.hudEnabled = !c.hudEnabled;
                Config.save();
                Chat.say("Display " + (c.hudEnabled ? "on" : "off"));
                return 1;
            }));

            root.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("lyrics").executes(ctx -> {
                Config c = Config.get();
                c.showLyrics = !c.showLyrics;
                Config.save();
                Chat.say("Lyrics " + (c.showLyrics ? "on" : "off"));
                return 1;
            }));

            root.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("offset")
                    .then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("ms", IntegerArgumentType.integer(-5000, 5000))
                            .executes(ctx -> {
                                Config c = Config.get();
                                c.lyricOffsetMs = IntegerArgumentType.getInteger(ctx, "ms");
                                Config.save();
                                Chat.say("Lyric offset set to " + c.lyricOffsetMs + " ms (positive = lyrics appear earlier).");
                                return 1;
                            })));

            root.then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("status").executes(ctx -> {
                PlaybackState.Snapshot s = PlaybackState.get();
                Chat.say("Track: " + (s.track() == null ? s.status() : s.track().title() + " - " + s.track().artist())
                        + " | Lyric lines: " + s.lyrics().size());
                return 1;
            }));

            root.executes(ctx -> {
                Chat.say("Commands: play, pause, playpause, next, prev, toggle, lyrics, offset <ms>, status");
                return 1;
            });

            dispatcher.register(root);
        });
    }
}
