package com.example;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

public class IceClient implements ClientModInitializer {
    // Gán keybind của bạn để đổi giá trị này: IceClient.esp = !IceClient.esp;
    public static boolean esp;
    // Đổi bằng keybind của bạn: IceClient.blockEsp = !IceClient.blockEsp;
    public static boolean blockEsp;
    public static boolean tracers = true;

    private static final Set<Block> TARGETS = new HashSet<>(List.of(
            Blocks.COAL_ORE,
            Blocks.DEEPSLATE_COAL_ORE,
            Blocks.IRON_ORE,
            Blocks.DEEPSLATE_IRON_ORE,
            Blocks.COPPER_ORE,
            Blocks.DEEPSLATE_COPPER_ORE,
            Blocks.GOLD_ORE,
            Blocks.DEEPSLATE_GOLD_ORE,
            Blocks.REDSTONE_ORE,
            Blocks.DEEPSLATE_REDSTONE_ORE,
            Blocks.EMERALD_ORE,
            Blocks.DEEPSLATE_EMERALD_ORE,
            Blocks.LAPIS_ORE,
            Blocks.DEEPSLATE_LAPIS_ORE,
            Blocks.DIAMOND_ORE,
            Blocks.DEEPSLATE_DIAMOND_ORE,
            Blocks.NETHER_GOLD_ORE,
            Blocks.NETHER_QUARTZ_ORE,
            Blocks.ANCIENT_DEBRIS));

    // Thêm hoặc bỏ block bất kỳ, ví dụ: IceClient.toggleBlock("minecraft:spawner");
    public static void toggleBlock(String id) {
        BuiltInRegistries.BLOCK.getOptional(Identifier.parse(id)).ifPresent(b -> {
            if (!TARGETS.remove(b)) TARGETS.add(b);
        });
    }
    private static final int MAX_BOXES = 2000;
    private static final int RADIUS = 24;
    private final List<BlockPos> found = new ArrayList<>();
    private int scanCooldown;

    @Override
    public void onInitializeClient() {
        FakeBase.register();

        // Nút mở menu trong màn hình tạm dừng
        ScreenEvents.AFTER_INIT.register((mc, screen, w, h) -> {
            if (screen instanceof PauseScreen) {
                Screens.getButtons(screen).add(Button.builder(Component.literal("Ice Client"),
                        b -> mc.setScreen(new IceScreen(screen))).bounds(5, 5, 90, 20).build());
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::storageEsp);
        ClientTickEvents.END_CLIENT_TICK.register(this::blockEspTick);

        HudElementRegistry.addLast(
                Identifier.fromNamespaceAndPath("iceclient", "hud"),
                (g, delta) -> draw(g));
    }

    private void draw(GuiGraphics g) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        BlockPos p = mc.player.blockPosition();

        g.drawString(mc.font, "Ice Client | FPS " + mc.getFps(), 5, 5, 0xFF55FFFF, true);
        g.drawString(mc.font, "XYZ " + p.getX() + " " + p.getY() + " " + p.getZ(), 5, 17, 0xFFFFFFFF, true);
    }

    private void storageEsp(Minecraft mc) {
        // Chỉ chạy trong singleplayer
        if (!esp || mc.player == null || mc.level == null || !mc.hasSingleplayerServer()) return;

        int cx = mc.player.chunkPosition().x;
        int cz = mc.player.chunkPosition().z;
        try (var ignored = mc.collectPerTickGizmos()) {
            for (int x = cx - 4; x <= cx + 4; x++) {
                for (int z = cz - 4; z <= cz + 4; z++) {
                    for (BlockEntity be : mc.level.getChunk(x, z).getBlockEntities().values()) {
                        if (be instanceof BaseContainerBlockEntity || be instanceof EnderChestBlockEntity) {
                            Gizmos.cuboid(new AABB(be.getBlockPos()), GizmoStyle.stroke(0xFF55FFFF))
                                    .setAlwaysOnTop();
                        }
                    }
                }
            }
        }
    }

    private void blockEspTick(Minecraft mc) {
        // Chỉ chạy trong singleplayer
        if (!blockEsp || mc.player == null || mc.level == null || !mc.hasSingleplayerServer()) {
            found.clear();
            scanCooldown = 0;
            return;
        }

        // Quét lại mỗi giây để đỡ lag
        if (--scanCooldown <= 0) {
            scanCooldown = 20;
            found.clear();
            BlockPos c = mc.player.blockPosition();
            for (BlockPos pos : BlockPos.betweenClosed(
                    c.offset(-RADIUS, -RADIUS, -RADIUS), c.offset(RADIUS, RADIUS, RADIUS))) {
                if (TARGETS.contains(mc.level.getBlockState(pos).getBlock())) {
                    found.add(pos.immutable());
                    if (found.size() >= MAX_BOXES) break;
                }
            }
        }

        try (var ignored = mc.collectPerTickGizmos()) {
            var start = mc.player.getEyePosition().add(mc.player.getLookAngle());
            for (BlockPos pos : found) {
                int rgb = mc.level.getBlockState(pos).getMapColor(mc.level, pos).col;
                int line = 0xFF000000 | rgb;
                Gizmos.cuboid(new AABB(pos), GizmoStyle.strokeAndFill(line, 2.0F, 0x40000000 | rgb))
                        .setAlwaysOnTop();
                if (tracers) {
                    Gizmos.line(start, pos.getCenter(), line).setAlwaysOnTop();
                }
            }
        }
    }

    static class IceScreen extends Screen {
        private final Screen parent;

        public IceScreen(Screen parent) {
            super(Component.literal("Ice Client"));
            this.parent = parent;
        }

        @Override
        protected void init() {
            int y = 20;
            add(y, "Storage ESP: " + onOff(IceClient.esp), () -> IceClient.esp = !IceClient.esp);
            add(y += 24, "Block ESP: " + onOff(IceClient.blockEsp), () -> IceClient.blockEsp = !IceClient.blockEsp);
            add(y += 24, "Tracer: " + onOff(IceClient.tracers), () -> IceClient.tracers = !IceClient.tracers);
            add(y += 24, "Hiện khung schematic", () -> FakeBase.load("base"));
            add(y += 24, "Xóa khung", FakeBase::clear);
            add(y += 24, "Dán base (không undo)", () -> FakeBase.build("base"));
            add(y + 24, "Đóng", this::onClose);
        }

        private void add(int y, String label, Runnable action) {
            addRenderableWidget(Button.builder(Component.literal(label), b -> {
                action.run();
                if (minecraft.screen == this) rebuildWidgets();
            }).bounds(width / 2 - 90, y, 180, 20).build());
        }

        private static String onOff(boolean value) {
            return value ? "BẬT" : "TẮT";
        }

        @Override
        public void onClose() {
            minecraft.setScreen(parent);
        }
    }

    static final class FakeBase {
        private static final int MAX_BLOCKS = 3000;
        private static final List<BlockPos> blocks = new ArrayList<>();

        public static void register() {
            ClientTickEvents.END_CLIENT_TICK.register(FakeBase::draw);
        }

        // Đọc <thư mục game>/iceclient/<name>.nbt và đặt tại chỗ đang đứng
        public static void load(String name) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null) return;
            Path file = mc.gameDirectory.toPath().resolve("iceclient").resolve(name + ".nbt");
            try {
                CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
                ListTag palette = root.getListOrEmpty("palette");
                ListTag list = root.getListOrEmpty("blocks");
                BlockPos origin = mc.player.blockPosition();
                blocks.clear();
                for (int i = 0; i < list.size() && blocks.size() < MAX_BLOCKS; i++) {
                    CompoundTag b = list.getCompoundOrEmpty(i);
                    String id = palette.getCompoundOrEmpty(b.getIntOr("state", 0)).getStringOr("Name", "");
                    if (id.equals("minecraft:air")) continue;
                    ListTag p = b.getListOrEmpty("pos");
                    blocks.add(origin.offset(p.getIntOr(0, 0), p.getIntOr(1, 0), p.getIntOr(2, 0)));
                }
            } catch (IOException e) {
                System.err.println("[IceClient] Không đọc được " + file + ": " + e.getMessage());
            }
        }

        // Dán cả schematic thành block thật tại chỗ đang đứng (chỉ singleplayer)
        public static void build(String name) {
            Minecraft mc = Minecraft.getInstance();
            IntegratedServer server = mc.getSingleplayerServer();
            if (mc.player == null || mc.level == null || server == null) return;
            Path file = mc.gameDirectory.toPath().resolve("iceclient").resolve(name + ".nbt");
            BlockPos origin = mc.player.blockPosition();
            var dimension = mc.level.dimension();
            try {
                CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
                ListTag palette = root.getListOrEmpty("palette");
                ListTag list = root.getListOrEmpty("blocks");
                server.execute(() -> {
                    ServerLevel level = server.getLevel(dimension);
                    if (level == null) return;
                    for (int i = 0; i < list.size(); i++) {
                        CompoundTag b = list.getCompoundOrEmpty(i);
                        BlockState state = NbtUtils.readBlockState(
                                BuiltInRegistries.BLOCK, palette.getCompoundOrEmpty(b.getIntOr("state", 0)));
                        if (state.isAir()) continue;
                        ListTag p = b.getListOrEmpty("pos");
                        level.setBlock(origin.offset(p.getIntOr(0, 0), p.getIntOr(1, 0), p.getIntOr(2, 0)), state, 2);
                    }
                });
            } catch (IOException e) {
                System.err.println("[IceClient] Không đọc được " + file + ": " + e.getMessage());
            }
        }

        public static void clear() {
            blocks.clear();
        }

        private static void draw(Minecraft mc) {
            if (mc.level == null) {
                blocks.clear();
                return;
            }
            if (blocks.isEmpty()) return;
            try (var ignored = mc.collectPerTickGizmos()) {
                for (BlockPos pos : blocks) {
                    Gizmos.cuboid(new AABB(pos), GizmoStyle.strokeAndFill(0xFF55FFFF, 1.0F, 0x3055FFFF));
                }
            }
        }
    }
}
