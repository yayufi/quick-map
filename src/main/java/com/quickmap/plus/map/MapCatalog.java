/* Adapted from World Map Plus, Copyright (c) 2026 KingKj52. See META-INF/LICENSE-World-Map-Plus.txt. */
package com.quickmap.plus.map;

import com.google.gson.*;
import java.io.*;
import java.nio.charset.*;
import java.util.*;
import javax.annotation.*;
import lombok.*;
import lombok.extern.slf4j.*;

/**
 * The maps the viewer knows about, and which of them covers a given world position.
 * <p>
 * Where the bounds of two maps overlap, the smaller one wins. The surface is by far the largest,
 * so a dungeon whose rectangle happens to touch it is chosen first. The wiki's extra maps, which
 * share coordinates with the standard ones, are only chosen for positions no standard map covers.
 */
@Slf4j
public final class MapCatalog
{
	private static final String RESOURCE = "/com/quickmap/plus/maps.json";

	@Getter
	private final List<MapInfo> maps;
	private final Map<Integer, MapInfo> byId = new HashMap<>();
	/** The same maps ordered smallest area first, which is the order position lookups test them. */
	private final List<MapInfo> bySpecificity;
	/** The wiki map version the bundled imagery was taken from. */
	@Getter
	private final String version;

	public MapCatalog(String version, List<MapInfo> maps)
	{
		this.version = version == null ? "" : version;
		this.maps = Collections.unmodifiableList(new ArrayList<>(maps));
		for (MapInfo map : maps)
		{
			byId.put(map.getId(), map);
		}
		List<MapInfo> sorted = new ArrayList<>(maps);
		sorted.sort((a, b) ->
		{
			if (a.isStandard() != b.isStandard())
			{
				return a.isStandard() ? -1 : 1;
			}
			return Long.compare(a.area(), b.area());
		});
		this.bySpecificity = Collections.unmodifiableList(sorted);
	}

	/** Reads the bundled catalogue. A missing or damaged resource gives an empty catalogue. */
	public static MapCatalog load(Gson gson)
	{
		try (InputStream in = MapCatalog.class.getResourceAsStream(RESOURCE))
		{
			if (in == null)
			{
				log.warn("World Map Plus: {} is missing from the plugin jar", RESOURCE);
				return new MapCatalog("", Collections.emptyList());
			}
			return read(gson, new InputStreamReader(in, StandardCharsets.UTF_8));
		}
		catch (IOException | JsonParseException e)
		{
			log.warn("World Map Plus: could not read {}", RESOURCE, e);
			return new MapCatalog("", Collections.emptyList());
		}
	}

	static MapCatalog read(Gson gson, Reader reader)
	{
		Resource resource = gson.fromJson(reader, Resource.class);
		if (resource == null || resource.maps == null)
		{
			return new MapCatalog("", Collections.emptyList());
		}
		List<MapInfo> list = new ArrayList<>();
		for (MapInfo map : resource.maps)
		{
			if (map != null && map.getName() != null)
			{
				list.add(map);
			}
		}
		return new MapCatalog(resource.version, list);
	}

	@Nullable
	public MapInfo byId(int id)
	{
		return byId.get(id);
	}

	/** The surface map, or the first map if the surface is not bundled. */
	@Nullable
	public MapInfo surface()
	{
		MapInfo surface = byId.get(MapInfo.SURFACE);
		return surface != null ? surface : maps.isEmpty() ? null : maps.get(0);
	}

	/** The shape of maps.json. Filled by Gson. */
	private static final class Resource
	{
		private String version;
		private MapInfo[] maps;
	}
}
