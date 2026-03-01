package com.autorespawn.mod;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

@Environment(EnvType.CLIENT)

public class AutoRespawnMod implements ClientModInitializer {

    public static final Logger LOGGER = LoggerFactory.getLogger("autorespawn");

    // The 500 random unique chat messages generated at startup
    public static final List<String> CHAT_MESSAGES = new ArrayList<>();

    // State machine
    private enum State {
        IDLE,           // Player alive, no spam active
        DEATH_WAIT,     // Waiting 0.5s after death before respawning
        POST_RESPAWN,   // Respawned, need to send /home 1, then wait 7s
        SPAM            // Spamming chat every 4s
    }

    private State state = State.IDLE;

    // Tick counters (20 ticks = 1 second)
    private int deathWaitTicks = 0;      // counts up to 10 (0.5s)
    private int homeWaitTicks = 0;       // counts up to 140 (7s)
    private int spamIntervalTicks = 0;   // counts up to 80 (4s)

    private boolean wasDeadLastTick = false;
    private boolean homeSent = false;

    private final Random random = new Random();

    @Override
    public void onInitializeClient() {
        generateMessages();

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            ClientPlayerEntity player = client.player;
            if (player == null) {
                // Not in game – reset
                resetState();
                wasDeadLastTick = false;
                return;
            }

            boolean isDead = player.isDead() || player.getHealth() <= 0f;

            switch (state) {
                case IDLE -> {
                    if (isDead && !wasDeadLastTick) {
                        // Player just died
                        LOGGER.info("[AutoRespawn] Player died. Waiting 0.5s...");
                        state = State.DEATH_WAIT;
                        deathWaitTicks = 0;
                    }
                }

                case DEATH_WAIT -> {
                    deathWaitTicks++;
                    if (deathWaitTicks >= 10) { // 0.5 seconds
                        LOGGER.info("[AutoRespawn] Respawning player...");
                        client.execute(() -> {
                            if (client.currentScreen != null) {
                                // Click the respawn button via the network handler
                                if (client.getNetworkHandler() != null) {
                                    client.getNetworkHandler().sendClientCommand(
                                        net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket.Mode.PERFORM_RESPAWN,
                                        0
                                    );
                                }
                            }
                        });
                        state = State.POST_RESPAWN;
                        homeWaitTicks = 0;
                        homeSent = false;
                    }
                }

                case POST_RESPAWN -> {
                    homeWaitTicks++;

                    // Send /home 1 on the very first tick after respawn (player should be alive)
                    if (!homeSent && !isDead && homeWaitTicks >= 5) {
                        LOGGER.info("[AutoRespawn] Sending /home 1");
                        sendCommand(client, "home 1");
                        homeSent = true;
                    }

                    // After 7 seconds (140 ticks) start spamming
                    if (homeWaitTicks >= 140) {
                        LOGGER.info("[AutoRespawn] Starting chat spam...");
                        state = State.SPAM;
                        spamIntervalTicks = 80; // Send immediately on first spam tick
                    }

                    // If player dies again during post-respawn phase
                    if (isDead && !wasDeadLastTick) {
                        LOGGER.info("[AutoRespawn] Died again during post-respawn. Restarting cycle.");
                        state = State.DEATH_WAIT;
                        deathWaitTicks = 0;
                    }
                }

                case SPAM -> {
                    // Check if player died
                    if (isDead && !wasDeadLastTick) {
                        LOGGER.info("[AutoRespawn] Died during spam. Restarting cycle.");
                        state = State.DEATH_WAIT;
                        deathWaitTicks = 0;
                        spamIntervalTicks = 0;
                        break;
                    }

                    spamIntervalTicks++;
                    if (spamIntervalTicks >= 80) { // 4 seconds
                        spamIntervalTicks = 0;
                        String msg = CHAT_MESSAGES.get(random.nextInt(CHAT_MESSAGES.size()));
                        LOGGER.info("[AutoRespawn] Sending chat: {}", msg);
                        sendChat(client, msg);
                    }
                }
            }

            wasDeadLastTick = isDead;
        });
    }

    private void resetState() {
        state = State.IDLE;
        deathWaitTicks = 0;
        homeWaitTicks = 0;
        spamIntervalTicks = 0;
        homeSent = false;
        wasDeadLastTick = false;
    }

    private void sendCommand(MinecraftClient client, String command) {
        client.execute(() -> {
            if (client.player != null && client.getNetworkHandler() != null) {
                client.getNetworkHandler().sendChatCommand(command);
            }
        });
    }

    private void sendChat(MinecraftClient client, String message) {
        client.execute(() -> {
            if (client.player != null && client.getNetworkHandler() != null) {
                client.getNetworkHandler().sendChatMessage(message);
            }
        });
    }

    /**
     * Generates 500 unique random strings of 5–10 lowercase letters.
     */
    private void generateMessages() {
        Set<String> seen = new LinkedHashSet<>();
        Random rng = new Random(42L); // Fixed seed for reproducibility
        int attempts = 0;
        while (seen.size() < 500 && attempts < 50000) {
            attempts++;
            int len = 5 + rng.nextInt(6); // 5 to 10
            StringBuilder sb = new StringBuilder(len);
            for (int i = 0; i < len; i++) {
                sb.append((char) ('a' + rng.nextInt(26)));
            }
            seen.add(sb.toString());
        }
        // If somehow we couldn't get 500 unique ones (extremely unlikely), fill with duplicates
        while (seen.size() < 500) {
            seen.add("filler" + seen.size());
        }
        CHAT_MESSAGES.addAll(seen);
        LOGGER.info("[AutoRespawn] Generated {} unique chat messages.", CHAT_MESSAGES.size());
    }
}
