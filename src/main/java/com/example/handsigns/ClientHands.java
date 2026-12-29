package com.example.handsigns;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;

public class ClientHands {
    // curls: thumb, index, middle, ring, pinky (0 = straight, 1 = closed)
    enum Sign {
        HELLO("Hello", 0, 0, 0, 0, 0, 0, 0),
        MIDDLE("Middle Finger", 1, 1, 0, 1, 1, 180, 0),
        THUMBS_UP("Thumbs Up", 0, 1, 1, 1, 1, 0, -90),
        PEACE("Peace", 1, 0, 0, 1, 1, 0, 0),
        POINT("Point", 1, 0, 1, 1, 1, 0, 0),
        ROCK("Rock On", 1, 0, 1, 1, 0, 0, 0),
        FIST("Fist", .7f, 1, 1, 1, 1, 0, 0);

        final String label;
        final float[] curl;
        final float yaw, roll;

        Sign(String label, float t, float i, float m, float r, float p, float yaw, float roll) {
            this.label = label;
            this.curl = new float[]{t, i, m, r, p};
            this.yaw = yaw;
            this.roll = roll;
        }
    }

    // A value that chases a target like a spring
    static class Spring {
        float value, old, speed;

        void tick(float target, float stiffness, float damping, float push) {
            old = value;
            speed = (speed + (target - value) * stiffness + push) * damping;
            value += speed;
        }

        float get(float partial) {
            return Mth.lerp(partial, old, value);
        }
    }

    static final Spring[] FINGERS = {new Spring(), new Spring(), new Spring(), new Spring(), new Spring()};
    static final Spring YAW = new Spring(), ROLL = new Spring(), PITCH = new Spring();
    static final ResourceLocation WHITE = new ResourceLocation("handsigns", "textures/white.png");

    static boolean visible = false, ragdoll = false;
    static int index = 0, ticks = 0;
    static float lastYaw, lastPitch;
    static double lastFall;

    static KeyMapping toggle, next, previous, flop;

    static KeyMapping key(String name, int code) {
        return new KeyMapping("key.handsigns." + name, InputConstants.Type.KEYSYM, code, "key.categories.handsigns");
    }

    @Mod.EventBusSubscriber(modid = "handsigns", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static class Keys {
        @SubscribeEvent
        public static void register(RegisterKeyMappingsEvent e) {
            e.register(toggle = key("toggle", GLFW.GLFW_KEY_H));
            e.register(next = key("next", GLFW.GLFW_KEY_G));
            e.register(previous = key("previous", GLFW.GLFW_KEY_B));
            e.register(flop = key("ragdoll", GLFW.GLFW_KEY_R));
        }
    }

    @Mod.EventBusSubscriber(modid = "handsigns", value = Dist.CLIENT)
    public static class Game {
        @SubscribeEvent
        public static void tick(TickEvent.ClientTickEvent e) {
            LocalPlayer player = Minecraft.getInstance().player;
            if (e.phase != TickEvent.Phase.END || player == null || Minecraft.getInstance().isPaused()) return;

            while (toggle.consumeClick()) {
                visible = !visible;
                say(player, visible ? "Hand: " + Sign.values()[index].label : "Hand signs off");
            }
            while (next.consumeClick()) change(player, 1);
            while (previous.consumeClick()) change(player, -1);
            while (flop.consumeClick()) {
                ragdoll = !ragdoll;
                say(player, "Ragdoll " + (ragdoll ? "ON" : "OFF"));
            }

            ticks++;
            Sign sign = Sign.values()[index];

            // How much the camera and body moved this tick
            float turnX = Mth.wrapDegrees(player.getYRot() - lastYaw);
            float turnY = player.getXRot() - lastPitch;
            double fall = player.getDeltaMovement().y;
            float jolt = (float) (fall - lastFall);
            lastYaw = player.getYRot();
            lastPitch = player.getXRot();
            lastFall = fall;

            float stiff = ragdoll ? .08f : .35f;
            float damp = ragdoll ? .88f : .55f;
            for (int i = 0; i < 5; i++) {
                float target = ragdoll ? .25f + i * .06f : sign.curl[i];
                float push = ragdoll ? (Math.abs(turnX) * .001f + jolt * .15f) * (1 + i * .2f) : 0;
                FINGERS[i].tick(target, stiff, damp, push);
            }

            float wave = sign == Sign.HELLO && !ragdoll ? Mth.sin(ticks * .6f) * 25 : 0;
            YAW.tick(sign.yaw, stiff, damp, ragdoll ? turnX * .25f : 0);
            ROLL.tick(sign.roll + wave, stiff, damp, ragdoll ? turnX * .5f : 0);
            PITCH.tick(ragdoll ? -55 : 0, stiff, damp, ragdoll ? turnY * .4f + jolt * 25 : 0);
        }

        static void change(LocalPlayer player, int step) {
            index = Math.floorMod(index + step, Sign.values().length);
            visible = true;
            say(player, "Hand: " + Sign.values()[index].label);
        }

        static void say(LocalPlayer player, String text) {
            player.displayClientMessage(Component.literal(text), true);
        }

        @SubscribeEvent
        public static void render(RenderHandEvent e) {
            if (!visible) return;
            e.setCanceled(true); // hide the vanilla hand and item
            if (e.getHand() != InteractionHand.MAIN_HAND) return;

            float pt = e.getPartialTick();
            PoseStack pose = e.getPoseStack();
            VertexConsumer out = e.getMultiBufferSource().getBuffer(RenderType.entityCutoutNoCull(WHITE));
            int light = e.getPackedLight();

            pose.pushPose();
            pose.translate(.38, -.34, -.75);
            pose.mulPose(Axis.ZP.rotationDegrees(ROLL.get(pt)));
            pose.mulPose(Axis.XP.rotationDegrees(PITCH.get(pt)));
            pose.mulPose(Axis.YP.rotationDegrees(YAW.get(pt)));

            // forearm, wrist, palm, thumb pad
            part(pose, out, light, .115f, -.42f, -.09f, .075f);
            part(pose, out, light, .105f, -.11f, .01f, .065f);
            part(pose, out, light, .17f, 0, .17f, .065f);
            box(pose, out, light, -.085f, .01f, -.045f, -.025f, .1f, .02f, 0xC68F70);

            float[] x = {-.064f, -.021f, .022f, .064f};
            float[] length = {.082f, .092f, .086f, .068f};
            for (int i = 0; i < 4; i++) {
                pose.pushPose();
                pose.translate(x[i], .165f, 0);
                finger(pose, out, light, FINGERS[i + 1].get(pt), length[i], .039f, 3);
                pose.popPose();
            }

            float t = FINGERS[0].get(pt);
            pose.pushPose();
            pose.translate(-.075f, .045f, -.01f);
            pose.mulPose(Axis.ZP.rotationDegrees(Mth.lerp(t, 70, -25)));
            pose.translate(0, 0, -.025f * t);
            finger(pose, out, light, t * .55f, .075f, .048f, 2);
            pose.popPose();

            pose.popPose();
        }
    }

    // Draws a chain of joints, each bending from the end of the one before
    static void finger(PoseStack pose, VertexConsumer out, int light, float curl, float length, float width, int joints) {
        float[] bend = {80, 95, 60};
        pose.pushPose();
        for (int j = 0; j < joints; j++) {
            pose.mulPose(Axis.XP.rotationDegrees(-curl * bend[j]));
            part(pose, out, light, width, 0, length, width);
            if (j == joints - 1) { // fingernail
                box(pose, out, light, -width * .3f, length * .4f, width * .4f,
                        width * .3f, length * .95f, width * .54f, 0xE8B4A8);
            }
            pose.translate(0, length, 0);
            length *= .75f;
            width *= .9f;
        }
        pose.popPose();
    }

    // Two crossed boxes give rounder edges than one cube
    static void part(PoseStack pose, VertexConsumer out, int light, float w, float y0, float y1, float d) {
        box(pose, out, light, -w / 2, y0, -d * .34f, w / 2, y1, d * .34f, 0xC68F70);
        box(pose, out, light, -w * .34f, y0 - .003f, -d / 2, w * .34f, y1 + .003f, d / 2, 0xC99273);
    }

    static void box(PoseStack pose, VertexConsumer out, int light,
                    float x0, float y0, float z0, float x1, float y1, float z1, int color) {
        float[][] c = {
                {x0, y0, z0}, {x1, y0, z0}, {x1, y1, z0}, {x0, y1, z0},
                {x0, y0, z1}, {x1, y0, z1}, {x1, y1, z1}, {x0, y1, z1}};
        int[][] faces = {{0, 3, 2, 1}, {4, 5, 6, 7}, {0, 4, 7, 3}, {1, 2, 6, 5}, {3, 7, 6, 2}, {0, 1, 5, 4}};
        int[][] normals = {{0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}, {0, 1, 0}, {0, -1, 0}};
        Matrix4f m = pose.last().pose();
        Matrix3f n = pose.last().normal();
        for (int f = 0; f < 6; f++) {
            for (int v : faces[f]) {
                out.vertex(m, c[v][0], c[v][1], c[v][2])
                        .color((color >> 16) & 255, (color >> 8) & 255, color & 255, 255)
                        .uv(.5f, .5f)
                        .overlayCoords(OverlayTexture.NO_OVERLAY)
                        .uv2(light)
                        .normal(n, normals[f][0], normals[f][1], normals[f][2])
                        .endVertex();
            }
        }
    }
}
