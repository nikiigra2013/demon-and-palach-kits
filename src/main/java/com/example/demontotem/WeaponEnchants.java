package com.example.demontotem;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ItemEnchantmentsComponent;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttribute;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Зачарования Помутнение, Заточка и Мощь (Топор Палача и Булава). */
public final class WeaponEnchants {
    private WeaponEnchants() {}

    private static final String MOD_ID = "demontotem";
    private static final EntityAttributeModifier.Operation ADD = EntityAttributeModifier.Operation.ADD_VALUE;
    private static final EntityAttributeModifier.Operation MUL = EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL;

    public static final Identifier CLOUDING = Identifier.of(MOD_ID, "clouding");     // Помутнение
    public static final Identifier SHARPENING = Identifier.of(MOD_ID, "sharpening"); // Заточка
    public static final Identifier MIGHT = Identifier.of(MOD_ID, "might");           // Мощь

    // ====== НАСТРОЙКИ ======
    private static final double MACE_MIN_HEIGHT = 9.0;        // минимальная высота падения для Помутнения на булаве
    private static final int MACE_DEBUFF_TICKS = 80;          // 4 сек
    private static final int MACE_BUFF_TICKS = 160;           // 8 сек на следующий удар
    private static final int MACE_IMMOBILE_TICKS = 60;        // 3 сек обездвиженности
    private static final double MACE_BUFF_DAMAGE = 0.15;      // +15% к урону следующего удара
    private static final double MIGHT_MACE_DAMAGE = 0.12;     // +12% к урону булавы
    private static final double MIGHT_AXE_DAMAGE = 6.0;       // 15 -> 21 у Топора Палача
    private static final double MIGHT_MACE_COOLDOWN_CUT = 0.15; // -15% к перезарядке булавы
    // =======================

    private static final Identifier MACE_SPEED = Identifier.of(MOD_ID, "mace_cloud_speed");
    private static final Identifier MACE_JUMP = Identifier.of(MOD_ID, "mace_cloud_jump");
    private static final Identifier MACE_DAMAGE = Identifier.of(MOD_ID, "mace_cloud_damage");
    private static final Identifier MACE_ATTACK_SPEED = Identifier.of(MOD_ID, "mace_cloud_attack_speed");
    private static final Identifier IMMOBILE_SPEED = Identifier.of(MOD_ID, "immobile_speed");
    private static final Identifier IMMOBILE_JUMP = Identifier.of(MOD_ID, "immobile_jump");
    private static final Identifier AXE_MIGHT_DAMAGE = Identifier.of(MOD_ID, "axe_might_damage");
    private static final Identifier MACE_MIGHT_ATTACK_SPEED = Identifier.of(MOD_ID, "mace_might_attack_speed");

    private static MinecraftServer server;
    private static boolean inExtraDamage = false;

    /** Игрок -> до какого тика действует бонус «следующий удар» (Помутнение, булава). */
    private static final Map<UUID, Long> CLOUD_BUFF = new HashMap<>();

    public static int level(ItemStack stack, Identifier id) {
        ItemEnchantmentsComponent comp = stack.getOrDefault(DataComponentTypes.ENCHANTMENTS, ItemEnchantmentsComponent.DEFAULT);
        for (RegistryEntry<Enchantment> entry : comp.getEnchantments()) {
            if (entry.matchesId(id)) {
                return comp.getLevel(entry);
            }
        }
        return 0;
    }

    /** Критический удар, как в обычной игре: в падении, не в воде, не на лестнице и т.д. */
    public static boolean isCrit(PlayerEntity player) {
        return player.fallDistance > 0.0
                && !player.isOnGround()
                && !player.isClimbing()
                && !player.isTouchingWater()
                && !player.hasStatusEffect(StatusEffects.BLINDNESS)
                && !player.hasVehicle()
                && !player.isSprinting();
    }

    private static ServerWorld worldOf(Entity entity) {
        if (server == null) return null;
        for (ServerWorld w : server.getWorlds()) {
            if (w.getEntity(entity.getUuid()) == entity) {
                return w;
            }
        }
        return null;
    }

    public static void init() {
        ServerTickEvents.END_SERVER_TICK.register(minecraftServer -> {
            server = minecraftServer;
            long now = TimedModifiers.now();
            CLOUD_BUFF.values().removeIf(until -> until < now);

            for (ServerPlayerEntity player : minecraftServer.getPlayerManager().getPlayerList()) {
                ItemStack main = player.getMainHandStack();
                boolean axeMight = main.isOf(ExecutionerAxe.AXE) && level(main, MIGHT) > 0;
                boolean maceMight = main.isOf(Items.MACE) && level(main, MIGHT) > 0;
                // Мощь: у топора 15 -> 21 урона, у булавы перезарядка удара -15%
                hold(player, EntityAttributes.ATTACK_DAMAGE, AXE_MIGHT_DAMAGE, MIGHT_AXE_DAMAGE, ADD, axeMight);
                hold(player, EntityAttributes.ATTACK_SPEED, MACE_MIGHT_ATTACK_SPEED,
                        1.0 / (1.0 - MIGHT_MACE_COOLDOWN_CUT) - 1.0, MUL, maceMight);
            }
        });

        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamageTaken, damageTaken, blocked) -> {
            if (blocked || inExtraDamage) return;
            if (!(source.getAttacker() instanceof ServerPlayerEntity attacker)) return;
            if (attacker == entity) return;

            boolean melee = source.isOf(DamageTypes.PLAYER_ATTACK);
            boolean smash = source.isOf(DamageTypes.MACE_SMASH);
            if (!melee && !smash) return;

            ItemStack weapon = attacker.getMainHandStack();
            if (melee && weapon.isOf(ExecutionerAxe.AXE)) {
                ExecutionerAxe.onHit(attacker, entity, weapon);
            } else if (weapon.isOf(Items.MACE)) {
                maceHit(attacker, entity, weapon, source, baseDamageTaken, smash);
            }
        });

        ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> {
            CLOUD_BUFF.clear();
            ExecutionerAxe.reset();
            server = null;
        });
    }

    private static void maceHit(ServerPlayerEntity attacker, LivingEntity target, ItemStack mace,
                                DamageSource source, float baseDamage, boolean smash) {
        double bonus = 0.0;

        // Мощь: +12% к урону булавы
        if (level(mace, MIGHT) > 0) {
            bonus += MIGHT_MACE_DAMAGE;
        }

        // Помутнение: критический удар булавой с высоты 9+ блоков
        if (level(mace, CLOUDING) > 0 && smash && attacker.fallDistance >= MACE_MIN_HEIGHT) {
            TimedModifiers.add(target, EntityAttributes.MOVEMENT_SPEED, MACE_SPEED, -0.20, MUL, MACE_DEBUFF_TICKS);
            TimedModifiers.add(target, EntityAttributes.JUMP_STRENGTH, MACE_JUMP, -0.30, MUL, MACE_DEBUFF_TICKS);
            TimedModifiers.add(target, EntityAttributes.ATTACK_DAMAGE, MACE_DAMAGE, -0.30, MUL, MACE_DEBUFF_TICKS);
            TimedModifiers.add(target, EntityAttributes.ATTACK_SPEED, MACE_ATTACK_SPEED, -0.10, MUL, MACE_DEBUFF_TICKS);

            Long until = CLOUD_BUFF.get(attacker.getUuid());
            if (until != null && until >= TimedModifiers.now()) {
                // 2-й удар с высоты в течение 8 сек: +15% урона и обездвиженность на 3 сек
                bonus += MACE_BUFF_DAMAGE;
                immobilize(target, MACE_IMMOBILE_TICKS);
                CLOUD_BUFF.remove(attacker.getUuid()); // счётчик сброшен: следующий удар снова «первый»
            } else {
                // 1-й удар с высоты: запоминаем на 8 сек
                CLOUD_BUFF.put(attacker.getUuid(), TimedModifiers.now() + MACE_BUFF_TICKS);
            }
        }

        if (bonus > 0.0) {
            extraDamage(target, source, baseDamage, bonus);
        }
    }

    /** Добавляет к только что нанесённому удару ещё bonus*100% урона. */
    private static void extraDamage(LivingEntity target, DamageSource source, float baseDamage, double bonus) {
        ServerWorld world = worldOf(target);
        if (world == null) return;
        inExtraDamage = true;
        try {
            // во время неуязвимости после удара проходит только разница, то есть ровно bonus от удара
            target.damage(world, source, baseDamage * (1.0F + (float) bonus));
        } finally {
            inExtraDamage = false;
        }
    }

    private static void immobilize(LivingEntity target, int ticks) {
        TimedModifiers.add(target, EntityAttributes.MOVEMENT_SPEED, IMMOBILE_SPEED, -1.0, MUL, ticks);
        TimedModifiers.add(target, EntityAttributes.JUMP_STRENGTH, IMMOBILE_JUMP, -1.0, MUL, ticks);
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
