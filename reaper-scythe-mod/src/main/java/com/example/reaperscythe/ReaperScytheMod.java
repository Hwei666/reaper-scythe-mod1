package com.example.reaperscythe;

import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.AttributeModifiersComponent;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.component.type.UnbreakableComponent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.AttributeModifierSlot;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributeModifier.Operation;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.particle.DustParticleEffect;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.literal;

public class ReaperScytheMod implements ModInitializer {

    public static final Identifier SCYTHE_ID = Identifier.of("reaperscythe", "reaper_scythe");

    private static final long BEAM_COOLDOWN_MS = 5000L;
    private static final long AOE_COOLDOWN_MS  = 15000L;

    private static final Map<UUID, Long> beamLastUse = new HashMap<>();
    private static final Map<UUID, Long> aoeLastUse  = new HashMap<>();

    public static ReaperScytheItem REAPER_SCYTHE;

    @Override
    public void onInitialize() {
        Item.Settings settings = new Item.Settings()
            .maxCount(1)
            .component(DataComponentTypes.ATTRIBUTE_MODIFIERS,
                AttributeModifiersComponent.builder()
                    .add(EntityAttributes.GENERIC_ATTACK_DAMAGE,
                        new EntityAttributeModifier(
                            Identifier.ofVanilla("base_attack_damage"),
                            7.0,            // base 1 + 7 = 8 attack damage
                            Operation.ADD_VALUE),
                        AttributeModifierSlot.MAIN_HAND)
                    .add(EntityAttributes.GENERIC_ATTACK_SPEED,
                        new EntityAttributeModifier(
                            Identifier.ofVanilla("base_attack_speed"),
                            -2.4,
                            Operation.ADD_VALUE),
                        AttributeModifierSlot.MAIN_HAND)
                    .build());

        REAPER_SCYTHE = Registry.register(Registries.ITEM, SCYTHE_ID, new ReaperScytheItem(settings));

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
            dispatcher.register(literal("reaperscythe")
                .requires(src -> src.hasPermissionLevel(2))
                .executes(ReaperScytheMod::giveScythe)
            )
        );

        UseItemCallback.EVENT.register((player, world, hand) -> {
            ItemStack stack = player.getStackInHand(hand);
            if (!stack.isOf(REAPER_SCYTHE)) return TypedActionResult.pass(stack);
            if (!(world instanceof ServerWorld serverWorld)) return TypedActionResult.pass(stack);
            if (!(player instanceof ServerPlayerEntity serverPlayer)) return TypedActionResult.pass(stack);

            if (player.isSneaking()) {
                return handleAoe(serverPlayer, serverWorld, stack);
            } else {
                return handleBeam(serverPlayer, serverWorld, stack);
            }
        });
    }

    // ── Beam (right-click) ───────────────────────────────────────────────────

    private static TypedActionResult<ItemStack> handleBeam(ServerPlayerEntity player, ServerWorld world, ItemStack stack) {
        UUID id = player.getUuid();
        long now = System.currentTimeMillis();
        long remaining = BEAM_COOLDOWN_MS - (now - beamLastUse.getOrDefault(id, 0L));

        if (remaining > 0) {
            player.sendMessage(
                Text.literal("Wither Beam: " + (remaining / 1000L + 1) + "s").formatted(Formatting.RED), true);
            return TypedActionResult.fail(stack);
        }

        beamLastUse.put(id, now);
        castBeam(player, world);
        return TypedActionResult.success(stack);
    }

    private static void castBeam(ServerPlayerEntity player, ServerWorld world) {
        Vec3d origin = player.getEyePos();
        Vec3d dir    = player.getRotationVec(1.0f).normalize();

        outerLoop:
        for (double d = 0; d <= 20.0; d += 0.5) {
            Vec3d pos = origin.add(dir.multiply(d));

            // dark purple dust particles
            world.spawnParticles(
                new DustParticleEffect(new Vector3f(0.35f, 0f, 0.6f), 1.2f),
                pos.x, pos.y, pos.z, 1, 0, 0, 0, 0);

            Box box = new Box(pos.x - 0.3, pos.y - 0.3, pos.z - 0.3,
                              pos.x + 0.3, pos.y + 0.3, pos.z + 0.3);
            for (Entity entity : world.getOtherEntities(player, box)) {
                if (entity instanceof LivingEntity target) {
                    target.damage(world, world.getDamageSources().playerAttack(player), 8.0f);
                    target.addStatusEffect(new StatusEffectInstance(StatusEffects.WITHER, 100, 1), player);
                    break outerLoop;
                }
            }
        }

        world.playSound(null, player.getBlockPos(),
            SoundEvents.ENTITY_WARDEN_SONIC_BOOM, SoundCategory.PLAYERS, 1.0f, 1.0f);
    }

    // ── Soul Harvest (sneak + right-click) ──────────────────────────────────

    private static TypedActionResult<ItemStack> handleAoe(ServerPlayerEntity player, ServerWorld world, ItemStack stack) {
        UUID id = player.getUuid();
        long now = System.currentTimeMillis();
        long remaining = AOE_COOLDOWN_MS - (now - aoeLastUse.getOrDefault(id, 0L));

        if (remaining > 0) {
            player.sendMessage(
                Text.literal("Soul Harvest: " + (remaining / 1000L + 1) + "s").formatted(Formatting.RED), true);
            return TypedActionResult.fail(stack);
        }

        aoeLastUse.put(id, now);

        Vec3d center = player.getPos();
        Box aoeBox = new Box(
            center.x - 30, center.y - 30, center.z - 30,
            center.x + 30, center.y + 30, center.z + 30);

        int hit = 0;
        for (Entity entity : world.getOtherEntities(player, aoeBox)) {
            if (!(entity instanceof LivingEntity target)) continue;
            if (center.distanceTo(entity.getPos()) > 30.0) continue;
            target.addStatusEffect(new StatusEffectInstance(StatusEffects.DARKNESS, 140, 0), player);
            target.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS,  120, 3), player); // Slowness IV
            hit++;
        }

        world.playSound(null, player.getBlockPos(),
            SoundEvents.ENTITY_WARDEN_SONIC_BOOM, SoundCategory.PLAYERS, 1.5f, 0.5f);
        player.sendMessage(
            Text.literal("Soul Harvest — " + hit + " soul" + (hit == 1 ? "" : "s") + " claimed.")
                .formatted(Formatting.DARK_PURPLE), true);

        return TypedActionResult.success(stack);
    }

    // ── /reaperscythe command ────────────────────────────────────────────────

    private static int giveScythe(CommandContext<ServerCommandSource> ctx) {
        ServerCommandSource src = ctx.getSource();
        if (!(src.getEntity() instanceof ServerPlayerEntity player)) {
            src.sendError(Text.literal("Only players can use this command."));
            return 0;
        }
        player.getInventory().insertStack(createScythe());
        player.sendMessage(Text.literal("You received the Reaper's Scythe.").formatted(Formatting.DARK_PURPLE), false);
        return 1;
    }

    public static ItemStack createScythe() {
        ItemStack stack = new ItemStack(REAPER_SCYTHE);
        stack.set(DataComponentTypes.CUSTOM_NAME,
            Text.literal("Reaper's Scythe")
                .formatted(Formatting.DARK_PURPLE)
                .styled(s -> s.withItalic(false)));
        stack.set(DataComponentTypes.LORE, new LoreComponent(List.of(
            Text.literal("Forged in the void between life and death.")
                .formatted(Formatting.DARK_GRAY).styled(s -> s.withItalic(false)),
            Text.literal(""),
            Text.literal("Right-Click: ").formatted(Formatting.LIGHT_PURPLE).styled(s -> s.withItalic(false))
                .append(Text.literal("Wither Beam").formatted(Formatting.GRAY).styled(s -> s.withItalic(false))),
            Text.literal("Sneak + Right-Click: ").formatted(Formatting.LIGHT_PURPLE).styled(s -> s.withItalic(false))
                .append(Text.literal("Soul Harvest (30 blocks)").formatted(Formatting.GRAY).styled(s -> s.withItalic(false)))
        )));
        stack.set(DataComponentTypes.UNBREAKABLE, new UnbreakableComponent(true));
        return stack;
    }
}
