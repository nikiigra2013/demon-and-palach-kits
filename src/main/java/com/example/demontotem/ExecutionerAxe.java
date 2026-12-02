package com.example.demontotem;

import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.AttributeModifierSlot;
import net.minecraft.component.type.AttributeModifiersComponent;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.Item;
import net.minecraft.item.ItemGroups;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.s2c.play.EntityVelocityUpdateS2CPacket;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Топор Палача. */
public final class ExecutionerAxe {
    private ExecutionerAxe() {}

    private static final String MOD_ID = "demontotem";
    private static final EntityAttributeModifier.Operation ADD = EntityAttributeModifier.Operation.ADD_VALUE;
    private static final EntityAttributeModifier.Operation MUL = EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL;

    public static Item AXE;

    // ====== НАСТРОЙКИ ======
    private static final double ATTACK_DAMAGE = 15.0;        // урон топора (с Остротой растёт как у мечей)
    private static final int COOLDOWN_TICKS = 240;           // 12 сек
    private static final int COOLDOWN_MIGHT_TICKS = 140;     // 7 сек с зачарованием Мощь
    private static final int ITEM_BLOCK_TICKS = 140;         // 7 сек запрета предметов цели
    private static final int HIT_EFFECT_TICKS = 80;          // 4 сек: Слабость и -15% к скорости
    private static final int MIGHT_SLOW_TICKS = 60;          // 3 сек: -7% к скорости (Мощь)
    private static final int STUPOR_TICKS = 100;             // 5 сек (Помутнение)
    private static final int BLEED_TICKS = 60;               // 3 сек (Заточка)
    private static final double LAUNCH_UP = 0.545;           // ~2 блока вверх
    private static final double LAUNCH_BACK = 0.69;          // ~6 блоков назад
    // =======================

    private static final Identifier AXE_SLOW = Identifier.of(MOD_ID, "axe_slow");
    private static final Identifier AXE_MIGHT_SLOW = Identifier.of(MOD_ID, "axe_might_slow");

    /** Подряд идущие удачные попадания каждого игрока. */
    private static final Map<UUID, Integer> STREAK = new HashMap<>();
    /** Тик последнего удачного попадания. */
    private static final Map<UUID, Long> LAST_HIT = new HashMap<>();

    public static void reset() {
        STREAK.clear();
        LAST_HIT.clear();
    }

    public static void init() {
        Identifier id = Identifier.of(MOD_ID, "executioner_axe");
        RegistryKey<Item> key = RegistryKey.of(RegistryKeys.ITEM, id);

        List<Text> lore = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            lore.add(Text.translatable("tooltip." + MOD_ID + ".executioner_axe." + i)
                    .formatted(Formatting.GRAY)
                    .styled(style -> style.withItalic(false)));
        }

        Item.Settings settings = new Item.Settings()
                .registryKey(key)
                .maxCount(1)
                .rarity(Rarity.EPIC)
                .enchantable(15)
                .component(DataComponentTypes.ATTRIBUTE_MODIFIERS, AttributeModifiersComponent.builder()
                        .add(EntityAttributes.ATTACK_DAMAGE,
                                new EntityAttributeModifier(Identifier.of("minecraft", "base_attack_damage"),
                                        ATTACK_DAMAGE - 1.0, ADD),
                                AttributeModifierSlot.MAINHAND)
                        .add(EntityAttributes.ATTACK_SPEED,
                                new EntityAttributeModifier(Identifier.of("minecraft", "base_attack_speed"),
                                        -3.0, ADD),
                                AttributeModifierSlot.MAINHAND)
                        .build())
                .component(DataComponentTypes.LORE, new LoreComponent(lore));

        AXE = Registry.register(Registries.ITEM, key, new Item(settings));

        ItemGroupEvents.modifyEntriesEvent(ItemGroups.COMBAT).register(entries -> entries.add(AXE));

        // Замах мимо (по воздуху / блоку): клиент присылает пакет
        PayloadTypeRegistry.playC2S().register(AxeSwingPayload.ID, AxeSwingPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(AxeSwingPayload.ID, (payload, context) -> {
            ServerPlayerEntity player = context.player();
            ItemStack stack = player.getMainHandStack();
            if (!stack.isOf(AXE)) return;
            if (player.getItemCooldownManager().isCoolingDown(stack)) return;

            // если в этот же момент попадания не было, серия попаданий прерывается
            long last = LAST_HIT.getOrDefault(player.getUuid(), -100L);
            if (TimedModifiers.now() - last > 2) {
                STREAK.remove(player.getUuid());
            }
            startCooldown(player, stack);
        });

        // Удар по существу: на перезарядке бить нельзя, иначе запускаем перезарядку (даже если урон не пройдёт)
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            ItemStack stack = player.getStackInHand(hand);
            if (!stack.isOf(AXE)) return ActionResult.PASS;
            if (player.getItemCooldownManager().isCoolingDown(stack)) return ActionResult.FAIL;
            if (player instanceof ServerPlayerEntity serverPlayer) {
                startCooldown(serverPlayer, stack);
            }
            return ActionResult.PASS;
        });
    }

    private static void startCooldown(ServerPlayerEntity player, ItemStack stack) {
        boolean might = WeaponEnchants.level(stack, WeaponEnchants.MIGHT) > 0;
        player.getItemCooldownManager().set(stack, might ? COOLDOWN_MIGHT_TICKS : COOLDOWN_TICKS);
    }

    /** Успешный удар Топором Палача. */
    static void onHit(ServerPlayerEntity attacker, LivingEntity target, ItemStack stack) {
        UUID id = attacker.getUuid();
        LAST_HIT.put(id, TimedModifiers.now());
        int streak = STREAK.merge(id, 1, Integer::sum);

        // Слабость и -15% к скорости на 4 сек
        target.addStatusEffect(new StatusEffectInstance(StatusEffects.WEAKNESS, HIT_EFFECT_TICKS, 0));
        TimedModifiers.add(target, EntityAttributes.MOVEMENT_SPEED, AXE_SLOW, -0.15, MUL, HIT_EFFECT_TICKS);

        // Перезарядка предметов у цели на 7 сек
        if (target instanceof ServerPlayerEntity victim) {
            var cooldowns = victim.getItemCooldownManager();
            cooldowns.set(new ItemStack(Items.ENDER_PEARL), ITEM_BLOCK_TICKS);
            cooldowns.set(new ItemStack(Items.WIND_CHARGE), ITEM_BLOCK_TICKS);
            cooldowns.set(new ItemStack(Items.ENCHANTED_GOLDEN_APPLE), ITEM_BLOCK_TICKS);
            cooldowns.set(new ItemStack(Items.GOLDEN_APPLE), ITEM_BLOCK_TICKS);
            cooldowns.set(new ItemStack(Items.FIREWORK_ROCKET), ITEM_BLOCK_TICKS);
        }

        // Мощь: ещё -7% к скорости на 3 сек
        if (WeaponEnchants.level(stack, WeaponEnchants.MIGHT) > 0) {
            TimedModifiers.add(target, EntityAttributes.MOVEMENT_SPEED, AXE_MIGHT_SLOW, -0.07, MUL, MIGHT_SLOW_TICKS);
        }

        // Помутнение: критический удар -> Ступор
        if (WeaponEnchants.level(stack, WeaponEnchants.CLOUDING) > 0 && WeaponEnchants.isCrit(attacker)) {
            target.addStatusEffect(new StatusEffectInstance(ModEffects.STUPOR, STUPOR_TICKS, 0));
            target.addStatusEffect(new StatusEffectInstance(StatusEffects.BLINDNESS, STUPOR_TICKS, 0));
            target.addStatusEffect(new StatusEffectInstance(StatusEffects.WEAKNESS, STUPOR_TICKS, 1)); // Слабость II
        }

        // Заточка: второе попадание подряд -> отбрасывание и Кровоточение
        if (WeaponEnchants.level(stack, WeaponEnchants.SHARPENING) > 0 && streak >= 2) {
            STREAK.remove(id);
            launch(target, attacker);
            target.addStatusEffect(new StatusEffectInstance(ModEffects.BLEEDING, BLEED_TICKS, 0));
        }
    }

    private static void launch(LivingEntity target, LivingEntity attacker) {
        double dx = target.getX() - attacker.getX();
        double dz = target.getZ() - attacker.getZ();
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1.0E-4) {
            Vec3d look = attacker.getRotationVec(1.0F);
            dx = look.x;
            dz = look.z;
            len = Math.sqrt(dx * dx + dz * dz);
            if (len < 1.0E-4) {
                dx = 0.0;
                dz = 1.0;
                len = 1.0;
            }
        }
        dx /= len;
        dz /= len;
        target.setVelocity(dx * LAUNCH_BACK, LAUNCH_UP, dz * LAUNCH_BACK);
        if (target instanceof ServerPlayerEntity player) {
            player.networkHandler.sendPacket(new EntityVelocityUpdateS2CPacket(player));
        }
    }
}
