package com.example.demontotem;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.entity.attribute.EntityAttribute;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.item.Item;
import net.minecraft.item.ItemGroups;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Тотем Палача. */
public final class ExecutionerTotem {
    private ExecutionerTotem() {}

    private static final String MOD_ID = "demontotem";
    private static final EntityAttributeModifier.Operation ADD = EntityAttributeModifier.Operation.ADD_VALUE;
    private static final EntityAttributeModifier.Operation MUL = EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL;

    public static Item TOTEM;

    // ====== НАСТРОЙКИ ======
    // пока тотем в руке
    private static final double HOLD_SPEED = -0.10;         // -10% к скорости
    private static final double HOLD_JUMP = -0.07;          // -7% к прыжку
    private static final double HOLD_DAMAGE = 3.0;          // +3 к урону
    private static final double HOLD_ATTACK_SPEED = -0.03;  // -3% к скорости атаки
    // способность на Z
    private static final int ABILITY_TICKS = 160;           // 8 сек
    private static final int COOLDOWN_TICKS = 340;          // 17 сек
    private static final double BUFF_DAMAGE = 5.0;          // +5 к урону
    private static final double BUFF_ATTACK_SPEED = 0.10;   // +10% к скорости атаки
    private static final int BLEED_TICKS = 60;              // кровоточение 3 сек
    private static final int BLEED_AMPLIFIER = 2;           // уровень 2 = 6 сердец вместо 2
    // =======================

    private static final Identifier HOLD_SPEED_ID = Identifier.of(MOD_ID, "ex_totem_speed");
    private static final Identifier HOLD_JUMP_ID = Identifier.of(MOD_ID, "ex_totem_jump");
    private static final Identifier HOLD_DAMAGE_ID = Identifier.of(MOD_ID, "ex_totem_damage");
    private static final Identifier HOLD_ATTACK_SPEED_ID = Identifier.of(MOD_ID, "ex_totem_attack_speed");
    private static final Identifier BUFF_DAMAGE_ID = Identifier.of(MOD_ID, "ex_totem_buff_damage");
    private static final Identifier BUFF_ATTACK_SPEED_ID = Identifier.of(MOD_ID, "ex_totem_buff_attack_speed");

    /** Игрок -> до какого тика активна способность. */
    private static final Map<UUID, Long> ACTIVE = new HashMap<>();

    public static void init() {
        Identifier id = Identifier.of(MOD_ID, "executioner_totem");
        RegistryKey<Item> key = RegistryKey.of(RegistryKeys.ITEM, id);

        List<Text> lore = new ArrayList<>();
        for (int i = 1; i <= 4; i++) {
            lore.add(Text.translatable("tooltip." + MOD_ID + ".executioner_totem." + i)
                    .formatted(Formatting.GRAY)
                    .styled(style -> style.withItalic(false)));
        }
        TOTEM = Registry.register(Registries.ITEM, key, new Item(new Item.Settings()
                .registryKey(key)
                .maxCount(1)
                .rarity(Rarity.EPIC)
                .component(DataComponentTypes.LORE, new LoreComponent(lore))));

        ItemGroupEvents.modifyEntriesEvent(ItemGroups.TOOLS).register(entries -> entries.add(TOTEM));

        // бонусы и штрафы, пока тотем в руке
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            long now = TimedModifiers.now();
            ACTIVE.values().removeIf(until -> until < now);
            for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
                boolean has = held(player) != null;
                hold(player, EntityAttributes.MOVEMENT_SPEED, HOLD_SPEED_ID, HOLD_SPEED, MUL, has);
                hold(player, EntityAttributes.JUMP_STRENGTH, HOLD_JUMP_ID, HOLD_JUMP, MUL, has);
                hold(player, EntityAttributes.ATTACK_DAMAGE, HOLD_DAMAGE_ID, HOLD_DAMAGE, ADD, has);
                hold(player, EntityAttributes.ATTACK_SPEED, HOLD_ATTACK_SPEED_ID, HOLD_ATTACK_SPEED, MUL, has);
            }
        });

        // во время способности каждый удар вызывает Кровоточение
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamageTaken, damageTaken, blocked) -> {
            if (blocked) return;
            if (!(source.getAttacker() instanceof ServerPlayerEntity attacker) || attacker == entity) return;
            if (!(source.isOf(DamageTypes.PLAYER_ATTACK) || source.isOf(DamageTypes.MACE_SMASH))) return;
            Long until = ACTIVE.get(attacker.getUuid());
            if (until == null || until < TimedModifiers.now()) return;
            entity.addStatusEffect(new StatusEffectInstance(ModEffects.BLEEDING, BLEED_TICKS, BLEED_AMPLIFIER));
        });

        ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> ACTIVE.clear());
    }

    /** Нажатие Z. Возвращает true, если у игрока в руке Тотем Палача (клавиша обработана). */
    public static boolean activate(ServerPlayerEntity player) {
        ItemStack totem = held(player);
        if (totem == null) return false;
        if (player.getItemCooldownManager().isCoolingDown(totem)) return true;

        TimedModifiers.add(player, EntityAttributes.ATTACK_DAMAGE, BUFF_DAMAGE_ID, BUFF_DAMAGE, ADD, ABILITY_TICKS);
        TimedModifiers.add(player, EntityAttributes.ATTACK_SPEED, BUFF_ATTACK_SPEED_ID, BUFF_ATTACK_SPEED, MUL, ABILITY_TICKS);
        ACTIVE.put(player.getUuid(), TimedModifiers.now() + ABILITY_TICKS);
        player.getItemCooldownManager().set(totem, COOLDOWN_TICKS);
        return true;
    }

    private static ItemStack held(ServerPlayerEntity player) {
        if (player.getMainHandStack().isOf(TOTEM)) return player.getMainHandStack();
        if (player.getOffHandStack().isOf(TOTEM)) return player.getOffHandStack();
        return null;
    }

    private static void hold(ServerPlayerEntity player, RegistryEntry<EntityAttribute> attribute, Identifier id,
                             double value, EntityAttributeModifier.Operation op, boolean wanted) {
        EntityAttributeInstance inst = player.getAttributeInstance(attribute);
        if (inst == null) return;
        boolean present = inst.hasModifier(id);
        if (wanted && !present) {
            inst.addTemporaryModifier(new EntityAttributeModifier(id, value, op));
        } else if (!wanted && present) {
            inst.removeModifier(id);
        }
    }
}
