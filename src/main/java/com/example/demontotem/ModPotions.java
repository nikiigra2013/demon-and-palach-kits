package com.example.demontotem;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ConsumableComponents;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.projectile.thrown.SnowballEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemGroups;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;
import net.minecraft.util.math.Box;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/** Пять особых зелий. */
public final class ModPotions {
    private ModPotions() {}

    private static final String MOD_ID = "demontotem";
    private static final EntityAttributeModifier.Operation MUL = EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL;
    private static final EntityAttributeModifier.Operation ADD = EntityAttributeModifier.Operation.ADD_VALUE;

    public static Item EXECUTIONER_POTION;
    public static Item TITAN_POTION;
    public static Item DEMON_POTION;
    public static Item FIRE_POTION;
    public static Item HELP_POTION;

    private static Identifier mod(String path) {
        return Identifier.of(MOD_ID, path);
    }

    // ===== идентификаторы модификаторов =====
    private static final Identifier EXEC_SPEED = mod("exec_speed");
    private static final Identifier EXEC_DAMAGE = mod("exec_damage");
    private static final Identifier TITAN_SPEED = mod("titan_speed");
    private static final Identifier TITAN_ATTACK_SPEED = mod("titan_attack_speed");
    private static final Identifier DEMON_ATTACK_SPEED = mod("demon_attack_speed");
    private static final Identifier DEMON_HEALTH = mod("demon_health");
    private static final Identifier FIRE_SPEED = mod("fire_speed");
    private static final Identifier FIRE_JUMP = mod("fire_jump");
    private static final Identifier HELP_JUMP = mod("help_jump");

    // Зелье палача: кто сейчас под эффектом -> до какого тика
    private static final Map<UUID, Long> EXEC_ACTIVE = new HashMap<>();

    // Зелье огня: сколько секунд горят пораженные цели
    private static final float FIRE_SECONDS = 5.0F;

    // Зелье огня: летящие снаряды
    private record Thrown(ServerWorld world, SnowballEntity entity) {}
    private static final List<Thrown> THROWN = new ArrayList<>();

    public static void init() {
        EXECUTIONER_POTION = register("executioner_potion",
                s -> new SpecialPotionItem(s, ModPotions::drinkExecutioner), true, 3);
        TITAN_POTION = register("titan_potion",
                s -> new SpecialPotionItem(s, ModPotions::drinkTitan), true, 2);
        DEMON_POTION = register("demon_potion",
                s -> new SpecialPotionItem(s, ModPotions::drinkDemon), true, 3);
        FIRE_POTION = register("fire_potion", FirePotionItem::new, false, 3);
        HELP_POTION = register("help_potion",
                s -> new SpecialPotionItem(s, ModPotions::drinkHelp), true, 2);

        ItemGroupEvents.modifyEntriesEvent(ItemGroups.FOOD_AND_DRINK).register(entries -> {
            entries.add(EXECUTIONER_POTION);
            entries.add(TITAN_POTION);
            entries.add(DEMON_POTION);
            entries.add(FIRE_POTION);
            entries.add(HELP_POTION);
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            TimedModifiers.tick();
            EXEC_ACTIVE.values().removeIf(until -> until <= TimedModifiers.now());
            tickThrown();
        });

        // Зелье палача: первый удар снимает эффект и даёт Слабость II на 10 секунд
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamageTaken, damageTaken, blocked) -> {
            if (source.getAttacker() instanceof ServerPlayerEntity attacker
                    && attacker != entity
                    && EXEC_ACTIVE.containsKey(attacker.getUuid())) {
                endExecutioner(attacker);
            }
        });
    }

    // ===== регистрация =====
    private static Item register(String name, Function<Item.Settings, Item> factory,
                                 boolean drinkable, int loreLines) {
        RegistryKey<Item> key = RegistryKey.of(RegistryKeys.ITEM, mod(name));
        Item.Settings settings = new Item.Settings()
                .registryKey(key)
                .maxCount(16)
                .rarity(Rarity.EPIC)
                .component(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true)
                .component(DataComponentTypes.LORE, lore(name, loreLines));
        if (drinkable) {
            settings = settings.component(DataComponentTypes.CONSUMABLE, ConsumableComponents.DRINK);
        }
        return Registry.register(Registries.ITEM, key, factory.apply(settings));
    }

    private static LoreComponent lore(String name, int lines) {
        List<Text> list = new ArrayList<>();
        for (int i = 1; i <= lines; i++) {
            list.add(Text.translatable("tooltip." + MOD_ID + "." + name + "." + i)
                    .formatted(Formatting.GRAY)
                    .styled(style -> style.withItalic(false)));
        }
        return new LoreComponent(list);
    }

    // ===== 1. Зелье палача =====
    private static void drinkExecutioner(ServerPlayerEntity p) {
        // невидимость 10 сек без частиц
        p.addStatusEffect(new StatusEffectInstance(StatusEffects.INVISIBILITY, 200, 0, false, false, true));
        TimedModifiers.add(p, EntityAttributes.MOVEMENT_SPEED, EXEC_SPEED, 0.15, MUL, 200);
        TimedModifiers.add(p, EntityAttributes.ATTACK_DAMAGE, EXEC_DAMAGE, 0.30, MUL, 200);
        EXEC_ACTIVE.put(p.getUuid(), TimedModifiers.now() + 200);
    }

    private static void endExecutioner(ServerPlayerEntity p) {
        EXEC_ACTIVE.remove(p.getUuid());
        TimedModifiers.remove(p, EntityAttributes.MOVEMENT_SPEED, EXEC_SPEED);
        TimedModifiers.remove(p, EntityAttributes.ATTACK_DAMAGE, EXEC_DAMAGE);
        p.removeStatusEffect(StatusEffects.INVISIBILITY);
        p.addStatusEffect(new StatusEffectInstance(StatusEffects.WEAKNESS, 200, 1)); // Слабость II, 10 сек
    }

    // ===== 2. Зелье титана =====
    private static void drinkTitan(ServerPlayerEntity p) {
        p.addStatusEffect(new StatusEffectInstance(StatusEffects.STRENGTH, 1200, 2)); // Сила III, 1 мин
        TimedModifiers.add(p, EntityAttributes.MOVEMENT_SPEED, TITAN_SPEED, -0.15, MUL, 1200);
        TimedModifiers.add(p, EntityAttributes.ATTACK_SPEED, TITAN_ATTACK_SPEED, 0.07, MUL, 1200);
    }

    // ===== 3. Зелье демона =====
    private static void drinkDemon(ServerPlayerEntity p) {
        p.addStatusEffect(new StatusEffectInstance(StatusEffects.STRENGTH, 1200, 0));  // Сила I, 1 мин
        p.addStatusEffect(new StatusEffectInstance(StatusEffects.SPEED, 1200, 1));     // Скорость II, 1 мин
        TimedModifiers.add(p, EntityAttributes.ATTACK_SPEED, DEMON_ATTACK_SPEED, 0.05, MUL, 1200);
        TimedModifiers.add(p, EntityAttributes.MAX_HEALTH, DEMON_HEALTH, -4.0, ADD, 600); // -2 сердца, 30 сек
    }

    // ===== 5. Зелье помощи =====
    private static void drinkHelp(ServerPlayerEntity p) {
        p.addStatusEffect(new StatusEffectInstance(StatusEffects.REGENERATION, 240, 1)); // Регенерация II, 12 сек
        p.addStatusEffect(new StatusEffectInstance(StatusEffects.SPEED, 100, 2));        // Скорость III, 5 сек
        TimedModifiers.add(p, EntityAttributes.JUMP_STRENGTH, HELP_JUMP, 0.30, MUL, 100);
    }

    // ===== 4. Зелье огня (бросаемое) =====
    static void trackThrown(ServerWorld world, SnowballEntity entity) {
        THROWN.add(new Thrown(world, entity));
    }

    private static void tickThrown() {
        Iterator<Thrown> it = THROWN.iterator();
        while (it.hasNext()) {
            Thrown t = it.next();
            if (t.entity().isRemoved()) { // снаряд упал
                it.remove();
                burst(t.world(), t.entity().getX(), t.entity().getY(), t.entity().getZ());
            }
        }
    }

    private static void burst(ServerWorld world, double x, double y, double z) {
        world.playSound(null, x, y, z, SoundEvents.ENTITY_SPLASH_POTION_BREAK, SoundCategory.PLAYERS, 1.0F, 1.0F);
        world.spawnParticles(ParticleTypes.FLAME, x, y + 0.3, z, 60, 1.0, 0.5, 1.0, 0.05);
        world.spawnParticles(ParticleTypes.SMOKE, x, y + 0.3, z, 30, 1.0, 0.5, 1.0, 0.02);

        Box box = new Box(x - 4, y - 3, z - 4, x + 4, y + 3, z + 4);
        for (LivingEntity e : world.getEntitiesByClass(LivingEntity.class, box, LivingEntity::isAlive)) {
            if (e.squaredDistanceTo(x, y, z) > 16.0) continue; // радиус 4 блока
            e.setOnFireFor(FIRE_SECONDS); // как у огненного шара гаста: цель горит
            e.addStatusEffect(new StatusEffectInstance(StatusEffects.WEAKNESS, 200, 0));
            e.addStatusEffect(new StatusEffectInstance(StatusEffects.BLINDNESS, 200, 0));
            TimedModifiers.add(e, EntityAttributes.MOVEMENT_SPEED, FIRE_SPEED, -0.10, MUL, 200);
            TimedModifiers.add(e, EntityAttributes.JUMP_STRENGTH, FIRE_JUMP, -0.10, MUL, 200);
        }
    }
}
