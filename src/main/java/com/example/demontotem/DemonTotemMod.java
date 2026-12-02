package com.example.demontotem;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.entity.attribute.EntityAttribute;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.Item;
import net.minecraft.item.ItemGroups;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.s2c.play.EntityStatusS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityVelocityUpdateS2CPacket;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.registry.tag.DamageTypeTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;
import net.minecraft.util.math.Vec3d;

import java.util.List;

public class DemonTotemMod implements ModInitializer {
    public static final String MOD_ID = "demontotem";

    // ====== НАСТРОЙКИ ======
    private static final double DAMAGE_BONUS = 2.0;      // +2 к урону
    private static final double JUMP_MULT = -0.15;       // -15% к прыжку
    private static final double SPEED_MULT = -0.02;      // -2% к скорости
    private static final double LEAP_VELOCITY = 1.34;    // рывок на Z (~10 блоков вверх)
    private static final int LEAP_COOLDOWN_TICKS = 240;  // перезарядка рывка, 12 секунд

    // Спасение от смерти (как тотем бессмертия)
    private static final float UNDYING_ABSORPTION_HP = 10.0F;  // 10 HP = 5 золотых сердец
    private static final int UNDYING_ABSORPTION_AMPLIFIER = 2; // потолок 12 HP, чтобы вместилось 10
    private static final int UNDYING_ABSORPTION_TICKS = 6000;  // золотые сердца держатся до 5 минут
    // =======================

    private static final Identifier DAMAGE_ID = Identifier.of(MOD_ID, "totem_damage");
    private static final Identifier JUMP_ID = Identifier.of(MOD_ID, "totem_jump");
    private static final Identifier SPEED_ID = Identifier.of(MOD_ID, "totem_speed");

    public static Item DEMON_TOTEM;

    @Override
    public void onInitialize() {
        ModPotions.init();
        ModEffects.init();
        ExecutionerAxe.init();
        WeaponEnchants.init();
        ExecutionerTotem.init();

        Identifier id = Identifier.of(MOD_ID, "demon_totem");
        RegistryKey<Item> key = RegistryKey.of(RegistryKeys.ITEM, id);
        DEMON_TOTEM = Registry.register(
                Registries.ITEM, key,
                new Item(new Item.Settings()
                        .registryKey(key)
                        .maxCount(1)
                        .rarity(Rarity.EPIC)
                        .component(DataComponentTypes.LORE, new LoreComponent(List.of(
                                line("tooltip.demontotem.damage", Formatting.BLUE),
                                line("tooltip.demontotem.jump", Formatting.RED),
                                line("tooltip.demontotem.speed", Formatting.RED),
                                line("tooltip.demontotem.leap", Formatting.GOLD),
                                line("tooltip.demontotem.undying", Formatting.YELLOW))))));

        ItemGroupEvents.modifyEntriesEvent(ItemGroups.TOOLS).register(entries -> entries.add(DEMON_TOTEM));

        // Бонусы к характеристикам, пока тотем в руке (основной или второй)
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
                boolean has = holdingTotem(player) != null;
                apply(player, EntityAttributes.ATTACK_DAMAGE, DAMAGE_ID, DAMAGE_BONUS,
                        EntityAttributeModifier.Operation.ADD_VALUE, has);
                apply(player, EntityAttributes.JUMP_STRENGTH, JUMP_ID, JUMP_MULT,
                        EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL, has);
                apply(player, EntityAttributes.MOVEMENT_SPEED, SPEED_ID, SPEED_MULT,
                        EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL, has);
            }
        });

        // Рывок на Z
        PayloadTypeRegistry.playC2S().register(LeapPayload.ID, LeapPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(LeapPayload.ID, (payload, context) -> {
            ServerPlayerEntity player = context.player();
            // Тотем Палача в руке (если в основной руке не Тотем демона) -> его способность
            if (!player.getMainHandStack().isOf(DEMON_TOTEM) && ExecutionerTotem.activate(player)) return;
            ItemStack totem = holdingTotem(player);
            if (totem == null) return;
            if (!player.isOnGround()) return;
            if (player.getItemCooldownManager().isCoolingDown(totem)) return;

            Vec3d v = player.getVelocity();
            player.setVelocity(v.x, LEAP_VELOCITY, v.z);
            player.networkHandler.sendPacket(new EntityVelocityUpdateS2CPacket(player));
            player.getItemCooldownManager().set(totem, LEAP_COOLDOWN_TICKS);
        });

        // Спасение от смерти, как у тотема бессмертия
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            if (!(entity instanceof ServerPlayerEntity player)) return true;
            // /kill и пустота не спасаются, как и у обычного тотема
            if (source.isIn(DamageTypeTags.BYPASSES_INVULNERABILITY)) return true;
            ItemStack totem = holdingTotem(player);
            if (totem == null) return true;

            totem.decrement(1); // тотем расходуется

            player.setHealth(1.0F);
            player.clearStatusEffects();
            player.addStatusEffect(new StatusEffectInstance(StatusEffects.REGENERATION, 900, 1));
            player.addStatusEffect(new StatusEffectInstance(StatusEffects.FIRE_RESISTANCE, 800, 0));
            player.addStatusEffect(new StatusEffectInstance(
                    StatusEffects.ABSORPTION, UNDYING_ABSORPTION_TICKS, UNDYING_ABSORPTION_AMPLIFIER));
            player.setAbsorptionAmount(UNDYING_ABSORPTION_HP); // ровно 5 золотых сердец

            // анимация и звук тотема (статус 35) — самому игроку и тем, кто рядом
            EntityStatusS2CPacket packet = new EntityStatusS2CPacket(player, (byte) 35);
            player.networkHandler.sendPacket(packet);
            for (ServerPlayerEntity other : PlayerLookup.tracking(player)) {
                other.networkHandler.sendPacket(packet);
            }
            return false; // смерть отменена
        });
    }

    /** Строка описания: без курсива, с цветом. */
    private static Text line(String key, Formatting color) {
        return Text.translatable(key).formatted(color).styled(style -> style.withItalic(false));
    }

    private static ItemStack holdingTotem(ServerPlayerEntity player) {
        if (player.getMainHandStack().isOf(DEMON_TOTEM)) return player.getMainHandStack();
        if (player.getOffHandStack().isOf(DEMON_TOTEM)) return player.getOffHandStack();
        return null;
    }

    private static void apply(ServerPlayerEntity player, RegistryEntry<EntityAttribute> attribute,
                              Identifier id, double value,
                              EntityAttributeModifier.Operation op, boolean active) {
        EntityAttributeInstance inst = player.getAttributeInstance(attribute);
        if (inst == null) return;
        boolean present = inst.hasModifier(id);
        if (active && !present) {
            inst.addTemporaryModifier(new EntityAttributeModifier(id, value, op));
        } else if (!active && present) {
            inst.removeModifier(id);
        }
    }
}
