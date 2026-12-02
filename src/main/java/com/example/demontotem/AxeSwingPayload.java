package com.example.demontotem;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** Пакет «игрок замахивается Топором Палача» (клиент -> сервер), нужен для замахов мимо. */
public record AxeSwingPayload() implements CustomPayload {
    public static final CustomPayload.Id<AxeSwingPayload> ID =
            new CustomPayload.Id<>(Identifier.of("demontotem", "axe_swing"));
    public static final PacketCodec<RegistryByteBuf, AxeSwingPayload> CODEC =
            PacketCodec.unit(new AxeSwingPayload());

    @Override
    public CustomPayload.Id<? extends CustomPayload> getId() {
        return ID;
    }
}
