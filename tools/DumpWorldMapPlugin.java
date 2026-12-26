import java.io.PrintWriter;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.game.AgilityShortcut;
import net.runelite.client.game.FishingSpot;

/** Prints what RuneLite's World Map plugin shows, from the client JAR on the class path. Never run by the plugin. */
public final class DumpWorldMapPlugin {
    private static final String PACKAGE = "net.runelite.client.plugins.worldmap.";
    private static final String[] TYPES = {"AgilityCourseLocation", "DungeonLocation", "FairyRingLocation",
        "FarmingPatchLocation", "FishingSpotLocation", "HunterAreaLocation", "MinigameLocation", "MiningSiteLocation",
        "MooringLocation", "RareTreeLocation", "RunecraftingAltarLocation", "SalvagingSpotLocation",
        "TeleportLocationData", "TransportationPointLocation"};

    private static Object field(Object of, String name) throws Exception {
        try {
            Field field = of.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(of);
        } catch (NoSuchFieldException absent) {
            return null;
        }
    }

    private static String text(Object value) {
        return value == null ? "" : value.toString().replace('\t', ' ').replace('\n', ' ');
    }

    public static void main(String[] args) throws Exception {
        List<String> rows = new ArrayList<>();
        for (String type : TYPES) {
            for (Object entry : Class.forName(PACKAGE + type).getEnumConstants()) {
                Object single = field(entry, "location"), many = field(entry, "locations");
                WorldPoint[] points = many != null ? (WorldPoint[]) many : new WorldPoint[]{(WorldPoint) single};
                for (WorldPoint at : points) {
                    if (at != null) rows.add(row(type, entry, at));
                }
            }
        }
        for (AgilityShortcut shortcut : AgilityShortcut.values()) {
            if (shortcut.getWorldMapLocation() != null) rows.add(row("AgilityShortcut", shortcut, shortcut.getWorldMapLocation()));
        }
        for (FishingSpot fish : FishingSpot.values()) {
            rows.add(String.join("\t", "Fish", fish.getWorldMapTooltip(), fish.getName()));
        }
        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(Path.of(args[0]), StandardCharsets.UTF_8))) {
            rows.forEach(out::println);
        }
    }

    private static String row(String type, Object entry, WorldPoint at) throws Exception {
        WorldPoint to = (WorldPoint) field(entry, "target");
        Object level = field(entry, "levelReq"), tip = field(entry, "tooltip");
        if (entry instanceof AgilityShortcut) {
            level = ((AgilityShortcut) entry).getLevel();
            tip = ((AgilityShortcut) entry).getTooltip();
        }
        if (tip == null) tip = field(entry, "code");
        Object rooftop = field(entry, "rooftopCourse"), needed = field(entry, "iconRequired");
        return String.join("\t", type, text(at.getX()), text(at.getY()), text(at.getPlane()), text(level), text(tip),
            to == null ? "" : to.getX() + " " + to.getY() + " " + to.getPlane(), text(field(entry, "type")),
            text(field(entry, "iconPath")), text(Boolean.TRUE.equals(rooftop) || Boolean.TRUE.equals(needed)));
    }
}
