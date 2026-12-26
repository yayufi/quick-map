package com.quickmap;

import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.Set;
import net.runelite.client.plugins.PluginDescriptor;
import org.junit.Test;
import static org.junit.Assert.*;

public class PluginMetadataTest {
    @Test public void theHubListingMatchesThePlugin() throws Exception {
        Properties hub = new Properties();
        try (Reader reader = Files.newBufferedReader(Path.of("runelite-plugin.properties"))) {
            hub.load(reader);
        }
        PluginDescriptor installed = QuickMapPlugin.class.getAnnotation(PluginDescriptor.class);
        assertEquals(installed.name(), hub.getProperty("displayName"));
        assertEquals(installed.description(), hub.getProperty("description"));
        assertEquals(Set.of(installed.tags()), Set.of(hub.getProperty("tags").split(",")));
        assertEquals(QuickMapPlugin.class.getName(), hub.getProperty("plugins"));
        assertTrue(installed.enabledByDefault());
    }
}
