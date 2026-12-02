package com.example.demontotem;

import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttribute;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** Временные модификаторы характеристик: добавляются на N тиков и сами снимаются. */
public final class TimedModifiers {
    private TimedModifiers() {}

    private record Entry(LivingEntity entity, RegistryEntry<EntityAttribute> attribute,
                         Identifier id, long expiry) {}

    private static final List<Entry> ENTRIES = new ArrayList<>();
    private static long now = 0;

    public static long now() {
        return now;
    }

    public static void add(LivingEntity entity, RegistryEntry<EntityAttribute> attribute, Identifier id,
                           double value, EntityAttributeModifier.Operation op, int ticks) {
        EntityAttributeInstance inst = entity.getAttributeInstance(attribute);
        if (inst == null) return;
        remove(entity, attribute, id); // повторное применение обновляет таймер
        inst.addTemporaryModifier(new EntityAttributeModifier(id, value, op));
        ENTRIES.add(new Entry(entity, attribute, id, now + ticks));
    }

    public static void remove(LivingEntity entity, RegistryEntry<EntityAttribute> attribute, Identifier id) {
        ENTRIES.removeIf(e -> e.entity() == entity && e.attribute().equals(attribute) && e.id().equals(id));
        EntityAttributeInstance inst = entity.getAttributeInstance(attribute);
        if (inst != null) inst.removeModifier(id);
    }

    /** Вызывается каждый серверный тик. */
    public static void tick() {
        now++;
        Iterator<Entry> it = ENTRIES.iterator();
        while (it.hasNext()) {
            Entry e = it.next();
            if (e.entity().isRemoved()) {
                it.remove();
                continue;
            }
            if (now >= e.expiry()) {
                it.remove();
                EntityAttributeInstance inst = e.entity().getAttributeInstance(e.attribute());
                if (inst != null) inst.removeModifier(e.id());
            }
        }
    }
}
