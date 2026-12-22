package com.lavatrap;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public class LavaTrapClient implements ClientModInitializer {
    private static final double REACH = 4.5;
    private static final long AIM_MS = 120;
    private static final long PICKUP_DELAY_MS = 500; // how long the lava stays
    private static final long GIVE_UP_MS = 5000;
    private static final int RETURN_TICKS = 6;

    private static KeyMapping key;
    private static BlockPos lavaPos;
    private static long placedAt, nextScoop;
    private static long pendingSince = -1;
    private static boolean scooping, returning;
    private static int pendingSlot = -1, previousSlot = -1, returnTick;
    private static float origYaw, origPitch, lastYaw, lastPitch, retYaw, retPitch;

    @Override
    public void onInitializeClient() {
        key = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.lavatrap.place", InputConstants.Type.KEYSYM, 66, // B
                KeyMapping.Category.register(
                        Identifier.fromNamespaceAndPath("lavatrap", "main"))));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (mc.player == null || mc.level == null || mc.gameMode == null) {
                lavaPos = null;
                pendingSince = -1;
                returning = false;
                return;
            }
            boolean pressed = key.consumeClick();
            long now = System.currentTimeMillis();

            if (pendingSince < 0) {
                if (lavaPos != null) {
                    if (!isLavaSource(mc.level, lavaPos) || now - placedAt > GIVE_UP_MS) {
                        lavaPos = null;
                    } else if (now >= nextScoop) {
                        start(mc, true);
                    }
                } else if (pressed) {
                    start(mc, false);
                }
            }

            if (pendingSince >= 0) {
                if (now - pendingSince >= AIM_MS) finish(mc);
                else aimTick(mc);
            } else if (returning) {
                returnTick(mc);
            }
        });
    }

    private static void start(Minecraft mc, boolean scoop) {
        LocalPlayer me = mc.player;
        if (scoop && !inReach(me, lavaPos)) return; // wait until you're close again
        if (!scoop && findTarget(mc, me) == null) return;

        Item wanted = scoop ? Items.BUCKET : Items.LAVA_BUCKET;
        Inventory inv = me.getInventory();
        int slot = -1;
        for (int i = 0; i < 9; i++) {
            if (inv.getItem(i).is(wanted)) {
                slot = i;
                break;
            }
        }
        if (slot == -1) return;

        scooping = scoop;
        returning = false;
        origYaw = lastYaw = me.getYRot();
        origPitch = lastPitch = me.getXRot();
        previousSlot = inv.getSelectedSlot();
        pendingSlot = slot;
        inv.setSelectedSlot(slot);
        pendingSince = System.currentTimeMillis();
    }

    private static void stop(Minecraft mc) {
        mc.player.getInventory().setSelectedSlot(previousSlot);
        pendingSince = -1;
        retYaw = lastYaw;
        retPitch = lastPitch;
        returnTick = 0;
        returning = true;
    }

    private static BlockPos findSpot(Minecraft mc) {
        if (scooping) return lavaPos;
        Player target = findTarget(mc, mc.player);
        if (target == null) return null;
        BlockPos ground = predictGround(mc.level, target);
        return ground == null ? null : ground.above();
    }

    private static Vec3 aimPoint(BlockPos spot) {
        if (scooping) return Vec3.atCenterOf(spot);
        return new Vec3(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5);
    }

    private static boolean inReach(LocalPlayer me, BlockPos pos) {
        return me.getEyePosition().distanceTo(Vec3.atCenterOf(pos)) <= REACH;
    }

    private static float yawTo(Vec3 d) {
        return (float) (Math.toDegrees(Math.atan2(d.z, d.x)) - 90.0);
    }

    private static float pitchTo(Vec3 d) {
        return (float) -Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z)));
    }

    private static float ease(float t) {
        t = Mth.clamp(t, 0f, 1f);
        return t * t * (3f - 2f * t);
    }

    private static void setView(LocalPlayer me, float yaw, float pitch) {
        pitch = Mth.clamp(pitch, -90f, 90f);
        me.setYRot(yaw);
        me.setXRot(pitch);
        lastYaw = yaw;
        lastPitch = pitch;
    }

    private static void aimTick(Minecraft mc) {
        BlockPos spot = findSpot(mc);
        if (spot == null) return;
        Vec3 d = aimPoint(spot).subtract(mc.player.getEyePosition());
        float e = ease((System.currentTimeMillis() - pendingSince) / (float) AIM_MS);
        setView(mc.player, origYaw + Mth.wrapDegrees(yawTo(d) - origYaw) * e,
                origPitch + (pitchTo(d) - origPitch) * e);
    }

    private static void returnTick(Minecraft mc) {
        LocalPlayer me = mc.player;
        if (Math.abs(Mth.wrapDegrees(me.getYRot() - lastYaw)) > 0.5f
                || Math.abs(me.getXRot() - lastPitch) > 0.5f) {
            returning = false; // you moved the mouse
            return;
        }
        returnTick++;
        float e = ease(returnTick / (float) RETURN_TICKS);
        setView(me, retYaw + Mth.wrapDegrees(origYaw - retYaw) * e,
                retPitch + (origPitch - retPitch) * e);
        if (returnTick >= RETURN_TICKS) returning = false;
    }

    private static void finish(Minecraft mc) {
        LocalPlayer me = mc.player;
        BlockPos spot = findSpot(mc);
        nextScoop = System.currentTimeMillis() + PICKUP_DELAY_MS; // also the retry wait
        if (spot == null || !inReach(me, spot)
                || (!scooping && !mc.level.getBlockState(spot).canBeReplaced())) {
            stop(mc);
            return;
        }

        Vec3 d = aimPoint(spot).subtract(me.getEyePosition());
        setView(me, yawTo(d), pitchTo(d));
        me.getInventory().setSelectedSlot(pendingSlot);

        if (me.pick(REACH, 1.0f, scooping) instanceof BlockHitResult hit
                && hit.getType() == HitResult.Type.BLOCK) {
            BlockPos affected = scooping
                    ? hit.getBlockPos()
                    : hit.getBlockPos().relative(hit.getDirection());
            if (affected.equals(spot)
                    && mc.gameMode.useItem(me, InteractionHand.MAIN_HAND).consumesAction()) {
                me.swing(InteractionHand.MAIN_HAND);
                if (scooping) {
                    lavaPos = null;
                } else {
                    lavaPos = spot;
                    placedAt = System.currentTimeMillis();
                }
            }
        }
        stop(mc);
    }

    private static boolean isLavaSource(Level level, BlockPos pos) {
        FluidState fluid = level.getFluidState(pos);
        return fluid.is(FluidTags.LAVA) && fluid.isSource();
    }

    private static Player findTarget(Minecraft mc, LocalPlayer me) {
        if (mc.crosshairPickEntity instanceof Player p && p != me && p.isAlive() && !p.isSpectator()) {
            return p;
        }
        Player best = null;
        double bestDist = 144.0;
        for (Player p : mc.level.players()) {
            if (p == me || !p.isAlive() || p.isSpectator()) continue;
            double dist = me.distanceToSqr(p);
            if (dist < bestDist) {
                bestDist = dist;
                best = p;
            }
        }
        return best;
    }

    private static BlockPos predictGround(Level level, Player p) {
        if (p.onGround()) return solidBelow(level, p.getX(), p.getY(), p.getZ());
        double vx = p.getX() - p.xo, vy = p.getY() - p.yo, vz = p.getZ() - p.zo;
        double x = p.getX(), y = p.getY(), z = p.getZ();
        for (int i = 0; i < 80; i++) {
            vy = (vy - 0.08) * 0.98;
            vx *= 0.91;
            vz *= 0.91;
            x += vx;
            y += vy;
            z += vz;
            if (vy < 0) {
                BlockPos ground = solidBelow(level, x, y, z);
                if (ground != null) return ground;
            }
            if (y < level.getMinY()) return null;
        }
        return null;
    }

    private static BlockPos solidBelow(Level level, double x, double y, double z) {
        BlockPos pos = BlockPos.containing(x, y - 0.01, z);
        return level.getBlockState(pos).getCollisionShape(level, pos).isEmpty() ? null : pos;
    }
}
