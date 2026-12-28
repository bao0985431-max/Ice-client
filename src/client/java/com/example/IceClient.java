package com.example;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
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
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

public class IceClient implements ClientModInitializer {
    // Gán keybind của bạn để đổi giá trị này: IceClient.esp = !IceClient.esp;
    public static boolean esp;
    // Đổi bằng keybind của bạn: IceClient.blockEsp = !IceClient.blockEsp;
    public static boolean blockEsp;
    public static boolean tracers = true;

    // Loại được chọn trong menu, mặc định không chọn gì
    static final Set<String> STORAGE = new HashSet<>();
    static final Set<String> BLOCKS = new HashSet<>();

    static final String[] COLOR_NAMES = {"Băng", "Đỏ", "Xanh lá", "Vàng", "Tím", "Trắng", "Cam"};
    static final int[] COLORS = {0x55FFFF, 0xFF5555, 0x55FF55, 0xFFFF55, 0xAA55FF, 0xFFFFFF, 0xFFAA00};
    static int storageColor = 0;
    static int blockColor = -1; // -1: màu theo từng block

    private int saveTimer;
    private String saved = "";

    private static Path configFile() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("config").resolve("iceclient.properties");
    }

    private void loadConfig() {
        if (!Files.exists(configFile())) return;
        Properties p = new Properties();
        try (var in = Files.newBufferedReader(configFile())) {
            p.load(in);
            esp = Boolean.parseBoolean(p.getProperty("esp", "false"));
            blockEsp = Boolean.parseBoolean(p.getProperty("blockEsp", "false"));
            tracers = Boolean.parseBoolean(p.getProperty("tracers", "true"));
            storageColor = Math.clamp(Integer.parseInt(p.getProperty("storageColor", "0")), 0, COLORS.length - 1);
            blockColor = Math.clamp(Integer.parseInt(p.getProperty("blockColor", "-1")), -1, COLORS.length - 1);
            for (String id : p.getProperty("storage", "").split(",")) if (!id.isEmpty()) STORAGE.add(id);
            for (String id : p.getProperty("blocks", "").split(",")) if (!id.isEmpty()) BLOCKS.add(id);
            FakeBase.selected = p.getProperty("base", FakeBase.selected);
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("[IceClient] Không đọc được cấu hình: " + e.getMessage());
        }
    }

    private void saveConfig() {
        Properties p = new Properties();
        p.setProperty("esp", String.valueOf(esp));
        p.setProperty("blockEsp", String.valueOf(blockEsp));
        p.setProperty("tracers", String.valueOf(tracers));
        p.setProperty("storageColor", String.valueOf(storageColor));
        p.setProperty("blockColor", String.valueOf(blockColor));
        p.setProperty("storage", String.join(",", STORAGE));
        p.setProperty("blocks", String.join(",", BLOCKS));
        p.setProperty("base", FakeBase.selected);
        String current = p.toString();
        if (current.equals(saved)) return;
        try {
            Files.createDirectories(configFile().getParent());
            try (var out = Files.newBufferedWriter(configFile())) {
                p.store(out, "Ice Client");
            }
            saved = current;
        } catch (IOException e) {
            System.err.println("[IceClient] Không lưu được cấu hình: " + e.getMessage());
        }
    }

    private static String path(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
    }

    private static boolean storageSelected(String p) {
        return STORAGE.stream().anyMatch(k -> switch (k) {
            case "chest" -> p.equals("chest") || p.endsWith("copper_chest");
            case "shulker_box" -> p.endsWith("shulker_box");
            case "furnace" -> p.equals("furnace") || p.equals("blast_furnace") || p.equals("smoker");
            default -> p.equals(k);
        });
    }

    private static boolean blockSelected(String p) {
        return BLOCKS.contains(p);
    }

    private static final int MAX_BOXES = 2000;
    private static final int RADIUS = 24;
    private final List<BlockPos> found = new ArrayList<>();
    private int scanCooldown;

    @Override
    public void onInitializeClient() {
        FakeBase.register();

        // Đọc cấu hình đã lưu, rồi tự lưu mỗi khi có thay đổi (kiểm tra mỗi giây)
        loadConfig();
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (++saveTimer >= 20) {
                saveTimer = 0;
                saveConfig();
            }
        });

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

        g.drawString(mc.font, "Ice Client 1.1.0 | FPS " + mc.getFps(), 5, 5, 0xFF55FFFF, true);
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
                        if (storageSelected(path(be.getBlockState()))) {
                            Gizmos.cuboid(new AABB(be.getBlockPos()), GizmoStyle.stroke(0xFF000000 | COLORS[storageColor]))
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
                if (blockSelected(path(mc.level.getBlockState(pos)))) {
                    found.add(pos.immutable());
                    if (found.size() >= MAX_BOXES) break;
                }
            }
        }

        try (var ignored = mc.collectPerTickGizmos()) {
            var start = mc.player.getEyePosition().add(mc.player.getLookAngle());
            for (BlockPos pos : found) {
                int rgb = blockColor < 0
                        ? mc.level.getBlockState(pos).getMapColor(mc.level, pos).col
                        : COLORS[blockColor];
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
        private static final int W = 100, H = 18, TOP = 24;
        private static final int ICE = 0xFF55DDFF;
        private final Screen parent;

        public IceScreen(Screen parent) {
            super(Component.literal("Ice Client 1.1.0"));
            this.parent = parent;
        }

        private record Entry(int col, int row, String name, boolean on, Runnable action) {}

        private int page; // 0: chính, 1: chọn rương

        private static final String[][] STORAGE_LIST = {
                {"Rương", "chest"}, {"Rương bẫy", "trapped_chest"}, {"Rương Ender", "ender_chest"},
                {"Thùng", "barrel"}, {"Shulker", "shulker_box"}, {"Phễu", "hopper"},
                {"Lò", "furnace"}, {"Máy phát", "dispenser"}, {"Máy thả", "dropper"}};

        private List<Entry> entries() {
            if (page != 0) {
                String[][] items = STORAGE_LIST;
                Set<String> chosen = STORAGE;
                List<Entry> list = new ArrayList<>();
                for (int i = 0; i < items.length; i++) {
                    String id = items[i][1];
                    list.add(new Entry(i % 2, i / 2, items[i][0], chosen.contains(id), () -> {
                        if (!chosen.remove(id)) chosen.add(id);
                    }));
                }
                list.add(new Entry(1, items.length / 2, "< Quay lại", false, () -> page = 0));
                return list;
            }
            return List.of(
                    new Entry(0, 0, "Storage ESP", IceClient.esp, () -> IceClient.esp = !IceClient.esp),
                    new Entry(0, 1, "Chọn rương >", false, () -> page = 1),
                    new Entry(0, 2, "Block ESP", IceClient.blockEsp, () -> IceClient.blockEsp = !IceClient.blockEsp),
                    new Entry(0, 3, "Chọn block >", false, () -> minecraft.setScreen(new BlockListScreen(this))),
                    new Entry(0, 4, "Tracer", IceClient.tracers, () -> IceClient.tracers = !IceClient.tracers),
                    new Entry(1, 0, "Hiện khung", false, () -> FakeBase.load(FakeBase.selected)),
                    new Entry(1, 1, "Xóa khung", false, FakeBase::clear),
                    new Entry(1, 2, "Dán base", false, () -> FakeBase.build(FakeBase.selected)),
                    new Entry(1, 3, "Rương: " + COLOR_NAMES[storageColor], false,
                            () -> storageColor = (storageColor + 1) % COLORS.length),
                    new Entry(0, 5, "Block: " + (blockColor < 0 ? "Gốc" : COLOR_NAMES[blockColor]), false,
                            () -> blockColor = blockColor + 1 >= COLORS.length ? -1 : blockColor + 1),
                    new Entry(1, 5, "Base: " + FakeBase.selected + " >", false,
                            () -> minecraft.setScreen(new BaseListScreen(this))),
                    new Entry(1, 4, "Đóng", false, this::onClose));
        }

        private int left(int col) {
            return width / 2 - W - 4 + col * (W + 8);
        }

        @Override
        public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
            super.render(g, mouseX, mouseY, delta);
            String[] titles = page == 0 ? new String[] {"ESP", "BASE"} : new String[] {"RƯƠNG", ""};
            for (int col = 0; col < 2; col++) {
                int x = left(col);
                g.fill(x, TOP, x + W, TOP + H, ICE);
                g.drawString(font, titles[col], x + 6, TOP + 5, 0xFF0B1420, false);
            }
            for (Entry e : entries()) {
                int x = left(e.col()), y = TOP + H + e.row() * H;
                g.fill(x, y, x + W, y + H - 1, e.on() ? 0xE01E6F8C : 0xE0141A24);
                if (e.on()) g.fill(x, y, x + 2, y + H - 1, ICE);
                g.drawString(font, e.name(), x + 8, y + 5, e.on() ? 0xFFFFFFFF : 0xFFAAB4C0, true);
            }
        }

        @Override
        public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
            for (Entry e : entries()) {
                int x = left(e.col()), y = TOP + H + e.row() * H;
                if (event.x() >= x && event.x() < x + W && event.y() >= y && event.y() < y + H - 1) {
                    e.action().run();
                    return true;
                }
            }
            return super.mouseClicked(event, doubled);
        }

        @Override
        public void onClose() {
            minecraft.setScreen(parent);
        }
    }

    static class BlockListScreen extends Screen {
        private static final int ROWS = 5, W = 130;
        private final Screen parent;
        private final List<Button> rows = new ArrayList<>();
        private String query = "";
        private int pageIndex;

        BlockListScreen(Screen parent) {
            super(Component.literal("Chọn block"));
            this.parent = parent;
        }

        @Override
        protected void init() {
            rows.clear();
            EditBox search = new EditBox(font, width / 2 - W, 8, W * 2, 18, Component.literal("Tìm block"));
            search.setValue(query);
            search.setHint(Component.literal("Tìm block..."));
            search.setResponder(text -> {
                query = text;
                pageIndex = 0;
                refresh();
            });
            addRenderableWidget(search);

            int y = 30 + ROWS * 20 + 4;
            addRenderableWidget(button("<", width / 2 - W, y, 40, () -> { pageIndex--; refresh(); }));
            addRenderableWidget(button("Bỏ hết", width / 2 - 86, y, 80, () -> { BLOCKS.clear(); refresh(); }));
            addRenderableWidget(button("Quay lại", width / 2 + 6, y, 80, this::onClose));
            addRenderableWidget(button(">", width / 2 + W - 40, y, 40, () -> { pageIndex++; refresh(); }));
            refresh();
        }

        private Button button(String label, int x, int y, int w, Runnable action) {
            return Button.builder(Component.literal(label), b -> action.run()).bounds(x, y, w, 20).build();
        }

        private void refresh() {
            rows.forEach(this::removeWidget);
            rows.clear();
            String q = query.toLowerCase();
            List<Block> found = BuiltInRegistries.BLOCK.stream()
                    .filter(b -> !b.defaultBlockState().isAir())
                    .filter(b -> b.getName().getString().toLowerCase().contains(q)
                            || BuiltInRegistries.BLOCK.getKey(b).getPath().contains(q))
                    .toList();
            int perPage = ROWS * 2;
            int last = Math.max(0, (found.size() - 1) / perPage);
            pageIndex = Math.max(0, Math.min(pageIndex, last));
            for (int i = 0; i < perPage && pageIndex * perPage + i < found.size(); i++) {
                Block block = found.get(pageIndex * perPage + i);
                String id = BuiltInRegistries.BLOCK.getKey(block).getPath();
                String label = (BLOCKS.contains(id) ? "[x] " : "[ ] ") + block.getName().getString();
                Button row = button(label, width / 2 - W + (i % 2) * W, 30 + (i / 2) * 20, W, () -> {
                    if (!BLOCKS.remove(id)) BLOCKS.add(id);
                    refresh();
                });
                rows.add(row);
                addRenderableWidget(row);
            }
        }

        @Override
        public void onClose() {
            minecraft.setScreen(parent);
        }
    }

    static class BaseListScreen extends Screen {
        private static final int PER_PAGE = 5;
        private final Screen parent;
        private int pageIndex;

        BaseListScreen(Screen parent) {
            super(Component.literal("Chọn base"));
            this.parent = parent;
        }

        @Override
        protected void init() {
            List<String> names = FakeBase.list();
            int last = Math.max(0, (names.size() - 1) / PER_PAGE);
            pageIndex = Math.max(0, Math.min(pageIndex, last));
            for (int i = 0; i < PER_PAGE && pageIndex * PER_PAGE + i < names.size(); i++) {
                String name = names.get(pageIndex * PER_PAGE + i);
                button((name.equals(FakeBase.selected) ? "[x] " : "") + name,
                        width / 2 - 100, 20 + i * 22, 200, () -> {
                            FakeBase.selected = name;
                            FakeBase.clear();
                            onClose();
                        });
            }
            if (names.isEmpty()) {
                button("Chưa có file .nbt trong thư mục iceclient", width / 2 - 130, 20, 260, () -> {});
            }
            int y = 24 + PER_PAGE * 22;
            button("<", width / 2 - 100, y, 40, () -> { pageIndex--; rebuildWidgets(); });
            button("Quay lại", width / 2 - 40, y, 80, this::onClose);
            button(">", width / 2 + 60, y, 40, () -> { pageIndex++; rebuildWidgets(); });
        }

        private void button(String label, int x, int y, int w, Runnable action) {
            addRenderableWidget(Button.builder(Component.literal(label), b -> action.run())
                    .bounds(x, y, w, 20).build());
        }

        @Override
        public void onClose() {
            minecraft.setScreen(parent);
        }
    }

    static final class FakeBase {
        private static final int MAX_BLOCKS = 6000;
        private static final List<BlockPos> blocks = new ArrayList<>();

        static String selected = "stizza_living_room";

        // Tên các file .nbt trong <thư mục game>/iceclient
        static List<String> list() {
            Path dir = Minecraft.getInstance().gameDirectory.toPath().resolve("iceclient");
            try {
                Files.createDirectories(dir);
                // Chép base đóng sẵn trong jar ra thư mục iceclient
                Path bundled = dir.resolve("stizza_living_room.nbt");
                if (!Files.exists(bundled)) {
                    try (var in = IceClient.class.getResourceAsStream("/stizza_living_room.nbt")) {
                        if (in != null) Files.copy(in, bundled);
                    }
                }
                try (var files = Files.list(dir)) {
                    return files.map(f -> f.getFileName().toString())
                            .filter(f -> f.endsWith(".nbt"))
                            .map(f -> f.substring(0, f.length() - 4))
                            .sorted()
                            .toList();
                }
            } catch (IOException e) {
                System.err.println("[IceClient] Không đọc được " + dir + ": " + e.getMessage());
                return List.of();
            }
        }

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
                        level.setBlock(origin.offset(p.getIntOr(0, 0), p.getIntOr(1, 0), p.getIntOr(2, 0)), state, 18);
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
