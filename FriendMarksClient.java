package dev.friendmarks;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.Entity;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.List;

public class FriendMarksClient implements ClientModInitializer {

    static volatile List<Marker> markers = List.of();
    private static KeyBinding addKey;
    private static KeyBinding addPublicKey;
    private static KeyBinding settingsKey;
    private static KeyBinding friendsKey;

    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(MarkersPayload.ID, (payload, context) -> markers = payload.markers());
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> ClientConfig.get().sendToServer());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> markers = List.of());

        addKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.friendmarks.add", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_M, "category.friendmarks"));
        addPublicKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.friendmarks.add_public", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_N, "category.friendmarks"));
        settingsKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.friendmarks.settings", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_K, "category.friendmarks"));
        friendsKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.friendmarks.friends", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_J, "category.friendmarks"));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (addKey.wasPressed()) placeAtCursor(client, false);
            while (addPublicKey.wasPressed()) placeAtCursor(client, true);
            while (settingsKey.wasPressed()) client.setScreen(new ConfigScreen(client.currentScreen));
            while (friendsKey.wasPressed()) client.setScreen(new FriendsScreen(client.currentScreen));
        });

        HudRenderCallback.EVENT.register(FriendMarksClient::renderHud);
        WorldRenderEvents.AFTER_TRANSLUCENT.register(BeamRenderer::render);
    }

    /** Метка ставится туда, куда смотрит курсор: на существо рядом или на блок до 300 блоков. */
    private static void placeAtCursor(MinecraftClient mc, boolean pub) {
        if (mc.player == null || mc.world == null) return;
        if (!ClientPlayNetworking.canSend(PlaceMarkerPayload.ID)) {
            mc.player.sendMessage(Text.literal("На сервере не установлен мод Friend Marks"), true);
            return;
        }

        BlockPos pos = null;
        HitResult cross = mc.crosshairTarget;
        if (cross instanceof EntityHitResult eh) {
            pos = eh.getEntity().getBlockPos();
        } else {
            Entity camEntity = mc.getCameraEntity();
            if (camEntity != null) {
                HitResult r = camEntity.raycast(300, 1.0f, false);
                if (r.getType() == HitResult.Type.BLOCK) pos = ((BlockHitResult) r).getBlockPos().up();
            }
        }

        if (pos == null) {
            mc.player.sendMessage(Text.literal("Наведи курсор на блок"), true);
            return;
        }
        ClientPlayNetworking.send(new PlaceMarkerPayload(pos, pub));
    }

    private static void renderHud(DrawContext ctx, RenderTickCounter tickCounter) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null || mc.options.hudHidden) return;
        List<Marker> list = markers;
        if (list.isEmpty()) return;

        String dim = mc.world.getRegistryKey().getValue().toString();
        String me = mc.player.getName().getString();

        Camera cam = mc.gameRenderer.getCamera();
        Vec3d camPos = cam.getPos();

        int w = ctx.getScaledWindowWidth();
        int h = ctx.getScaledWindowHeight();
        double fov = mc.options.getFov().getValue();
        double tanY = Math.tan(Math.toRadians(fov) / 2.0);
        double tanX = tanY * w / (double) h;

        double yaw = Math.toRadians(cam.getYaw());
        double pitch = Math.toRadians(cam.getPitch());
        double sy = Math.sin(yaw), cy = Math.cos(yaw), sp = Math.sin(pitch), cp = Math.cos(pitch);
        Vec3d forward = new Vec3d(-sy * cp, -sp, cy * cp);
        Vec3d right = new Vec3d(-cy, 0, -sy);
        Vec3d up = new Vec3d(-sy * sp, cp, cy * sp);

        for (Marker m : list) {
            if (!m.dimension().equals(dim)) continue;

            Vec3d d = new Vec3d(m.x() + 0.5, m.y() + 0.5, m.z() + 0.5).subtract(camPos);
            double dist = d.length();
            double fw = d.dotProduct(forward);
            double rt = d.dotProduct(right);
            double upv = d.dotProduct(up);

            double sx, syScreen;
            if (fw > 0.1) {
                sx = w / 2.0 + (rt / fw) / tanX * (w / 2.0);
                syScreen = h / 2.0 - (upv / fw) / tanY * (h / 2.0);
            } else { // метка позади — прижимаем к краю экрана
                sx = rt > 0 ? w : 0;
                syScreen = h / 2.0;
            }
            int x = (int) Math.max(45, Math.min(w - 45, sx));
            int y = (int) Math.max(12, Math.min(h - 30, syScreen));

            int color = 0xFF000000 | (m.color() & 0xFFFFFF);

            ctx.fill(x - 3, y - 3, x + 3, y + 3, color);
            String title = m.owner().equals(me) ? m.name() : m.name() + " (" + m.owner() + ")";
            ctx.drawCenteredTextWithShadow(mc.textRenderer, title, x, y - 14, color);
            ctx.drawCenteredTextWithShadow(mc.textRenderer, Math.round(dist) + " м", x, y + 6, 0xFFFFFFFF);
        }
    }
}
