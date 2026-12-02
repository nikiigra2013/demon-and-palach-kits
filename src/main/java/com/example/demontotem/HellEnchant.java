package com.example.demontotem;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ItemEnchantmentsComponent;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Зачарование ада (demontotem:hell), уровни I-V, для мечей и булавы.
 * Срабатывает, когда игрок бьёт, находясь в падении (как удар булавой / крит с высоты).
 * Поджигает цель огнём, который не гасится зачарованием «Огнеупорность»,
 * а на уровнях IV-V не гасится и эффектом «Огнестойкость».
 */
public class HellEnchant implements ModInitializer {
    private static final Identifier HELL_ID = Identifier.of("demontotem", "hell");

    // ====== НАСТРОЙКИ (индекс 0 = уровень I, ... индекс 4 = уровень V) ======
    /** Длительность горения в секундах. */
    private static final int[] DURATION_SECONDS = {3, 4, 4, 4, 5};
    /** Урон в сердцах в секунду. */
    private static final int[] HEARTS_PER_SECOND = {1, 2, 3, 4, 5};
    /** С этого уровня эффект «Огнестойкость» не защищает от горения. */
    private static final int IGNORE_FIRE_RESISTANCE_FROM_LEVEL = 4;
    /** Минимальная высота падения, чтобы зачарование сработало (как у булавы). */
    private static final double MIN_FALL_DISTANCE = 1.5;
    // =========================================================================

    private static final Map<LivingEntity, Burn> BURNING = new HashMap<>();

    private static class Burn {
        final int level;
        int ticksLeft;
        int age = 0;

        Burn(int level) {
            this.level = level;
            this.ticksLeft = DURATION_SECONDS[idx(level)] * 20;
        }
    }

    private static int idx(int level) {
        return Math.max(1, Math.min(level, 5)) - 1;
    }

    private static int hellLevel(ItemStack stack) {
        ItemEnchantmentsComponent comp = stack.getOrDefault(DataComponentTypes.ENCHANTMENTS, ItemEnchantmentsComponent.DEFAULT);
        for (RegistryEntry<Enchantment> entry : comp.getEnchantments()) {
            if (entry.matchesId(HELL_ID)) {
                return comp.getLevel(entry);
            }
        }
        return 0;
    }

    @Override
    public void onInitialize() {
        // Удар с высоты зачарованным оружием -> поджигаем цель
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamageTaken, damageTaken, blocked) -> {
            if (blocked) return;
            if (!(source.isOf(DamageTypes.PLAYER_ATTACK) || source.isOf(DamageTypes.MACE_SMASH))) return;
            if (!(source.getAttacker() instanceof LivingEntity attacker)) return;
            if (attacker.fallDistance <= MIN_FALL_DISTANCE) return;

            int level = hellLevel(attacker.getMainHandStack());
            if (level <= 0) return;

            BURNING.put(entity, new Burn(level));
        });

        // Пока цель горит от нашего зачарования, обычный урон от огня отключаем
        // (вместо него наш собственный урон, который не зависит от «Огнеупорности»)
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) ->
                !(BURNING.containsKey(entity) && source.isOf(DamageTypes.ON_FIRE)));

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            Iterator<Map.Entry<LivingEntity, Burn>> it = BURNING.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<LivingEntity, Burn> e = it.next();
                LivingEntity target = e.getKey();
                Burn burn = e.getValue();

                if (!target.isAlive() || target.isRemoved()) {
                    it.remove();
                    continue;
                }

                ServerWorld world = null;
                for (ServerWorld w : server.getWorlds()) {
                    if (w.getEntity(target.getUuid()) == target) {
                        world = w;
                        break;
                    }
                }
                if (world == null) {
                    it.remove();
                    continue;
                }

                burn.age++;
                burn.ticksLeft--;

                // Огонь на модели цели
                target.setFireTicks(Math.max(burn.ticksLeft, 1));

                // Раз в секунду наносим урон
                if (burn.age % 20 == 0) {
                    boolean resisted = burn.level < IGNORE_FIRE_RESISTANCE_FROM_LEVEL
                            && target.hasStatusEffect(StatusEffects.FIRE_RESISTANCE);
                    if (!resisted) {
                        float damage = HEARTS_PER_SECOND[idx(burn.level)] * 2.0f;
                        target.damage(world, world.getDamageSources().magic(), damage);
                    }
                }

                if (burn.ticksLeft <= 0) {
                    target.extinguish();
                    it.remove();
                }
            }
        });

        ServerLifecycleEvents.SERVER_STOPPED.register(server -> BURNING.clear());
    }
}
