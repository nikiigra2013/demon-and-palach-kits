package com.example.demontotem;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.util.Identifier;

public class DemonTotemClient implements ClientModInitializer {
    private static KeyBinding leapKey;

    @Override
    public void onInitializeClient() {
        leapKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.demontotem.leap",
                InputUtil.Type.KEYSYM,
                90, // клавиша Z
                KeyBinding.Category.create(Identifier.of("demontotem", "main"))));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            // Топор Палача: пока зажата кнопка атаки, сообщаем серверу о замахе (для перезарядки при промахе)
            if (client.player != null && client.currentScreen == null
                    && client.player.getMainHandStack().isOf(ExecutionerAxe.AXE)
                    && client.options.attackKey.isPressed()) {
                ClientPlayNetworking.send(new AxeSwingPayload());
            }

            while (leapKey.wasPressed()) {
                if (client.player != null) {
                    ClientPlayNetworking.send(new LeapPayload());
                }
            }
        });
    }
}
