package com.example.demontotem;

import net.minecraft.entity.LivingEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.world.World;

import java.util.function.Consumer;

/** Питьевое зелье: после выпивания вызывает заданное действие. */
public class SpecialPotionItem extends Item {
    private final Consumer<ServerPlayerEntity> onDrink;

    public SpecialPotionItem(Item.Settings settings, Consumer<ServerPlayerEntity> onDrink) {
        super(settings);
        this.onDrink = onDrink;
    }

    @Override
    public ItemStack finishUsing(ItemStack stack, World world, LivingEntity user) {
        if (user instanceof ServerPlayerEntity player) {
            onDrink.accept(player);
        }
        return super.finishUsing(stack, world, user);
    }
}
