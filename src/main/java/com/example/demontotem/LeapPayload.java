package com.example.demontotem;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** Пакет «игрок нажал Z» (клиент -> сервер). */
public record LeapPayload() implements CustomPayload {
    public static final CustomPayload.Id<LeapPayload> ID =
            new CustomPayload.Id<>(Identifier.of("demontotem", "leap"));
    public static final PacketCodec<RegistryByteBuf, LeapPayload> CODEC =
            PacketCodec.unit(new LeapPayload());

    @Override
    public CustomPayload.Id<? extends CustomPayload> getId() {
        return ID;
    }
}
