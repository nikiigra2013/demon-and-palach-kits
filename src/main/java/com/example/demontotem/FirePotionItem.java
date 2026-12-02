package com.example.demontotem;

import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.thrown.SnowballEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.world.World;

/** Бросаемое зелье: летит как снаряд и при падении накладывает эффекты вокруг. */
public class FirePotionItem extends Item {
    public FirePotionItem(Item.Settings settings) {
        super(settings);
    }

    @Override
    public ActionResult use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (!(world instanceof ServerWorld serverWorld)) {
            return ActionResult.SUCCESS;
        }

        world.playSound(null, user.getX(), user.getY(), user.getZ(),
                SoundEvents.ENTITY_SPLASH_POTION_THROW, SoundCategory.PLAYERS, 0.5F, 0.4F);

        // летит снаряд-снежок с моделью нашего зелья; место падения ловим в ModPotions
        SnowballEntity projectile = new SnowballEntity(serverWorld, user, stack.copyWithCount(1));
        projectile.setVelocity(user, user.getPitch(), user.getYaw(), -20.0F, 0.5F, 1.0F);
        serverWorld.spawnEntity(projectile);
        ModPotions.trackThrown(serverWorld, projectile);

        if (!user.isCreative()) {
            stack.decrement(1);
        }
        return ActionResult.SUCCESS;
    }
}
