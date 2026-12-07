package dev.targethud;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;

public class TargetHudClient implements ClientModInitializer {
    public static final String MOD_ID = "targethud";

    @Override
    public void onInitializeClient() {
        // Запоминаем цель: сущность, по которой ударил локальный игрок.
        // (В одиночной игре событие приходит и с серверного потока — отсеиваем проверкой на локального игрока.)
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
            if (player == Minecraft.getInstance().player && entity instanceof LivingEntity living) {
                TargetHud.INSTANCE.onAttack(living);
            }
            return InteractionResult.PASS;
        });

        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(MOD_ID, "target_hud"), TargetHud.INSTANCE::render);
    }
}
