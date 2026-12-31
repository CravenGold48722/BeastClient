/*
 * Copyright (c) 2014-2026 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.util;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Item;
import net.wurstclient.settings.FileSetting;
import net.wurstclient.util.json.JsonException;
import net.wurstclient.util.json.JsonUtils;
import net.wurstclient.util.json.WsonArray;
import net.wurstclient.util.json.WsonObject;

public final class AutoBuildTemplate
{
	private final Path path;
	private final String name;
	/** Position (left, up, front) -> block name, each position once. */
	private final LinkedHashMap<BlockPos, String> blocks;
	
	private AutoBuildTemplate(Path path, LinkedHashMap<BlockPos, String> blocks)
	{
		this.path = path;
		String fileName = path.getFileName().toString();
		name = fileName.substring(0, fileName.lastIndexOf("."));
		this.blocks = blocks;
	}
	
	private AutoBuildTemplate(String name,
		LinkedHashMap<BlockPos, String> blocks)
	{
		path = null;
		this.name = name;
		this.blocks = blocks;
	}
	
	/**
	 * A template that isn't a file (.autobuild "text"): positions only, built
	 * from whatever blocks are in the hotbar.
	 */
	public static AutoBuildTemplate createGenerated(String name,
		LinkedHashSet<BlockPos> blocks)
	{
		LinkedHashMap<BlockPos, String> generated = new LinkedHashMap<>();
		for(BlockPos pos : blocks)
			generated.put(pos, "");
		
		return new AutoBuildTemplate(name, generated);
	}
	
	public static AutoBuildTemplate load(Path path)
		throws IOException, JsonException
	{
		WsonObject json = JsonUtils.parseFileToObject(path);
		int version = json.getInt("version", 1);
		
		WsonArray jsonBlocks = json.getArray("blocks");
		LinkedHashMap<BlockPos, String> loadedBlocks = new LinkedHashMap<>();
		if(jsonBlocks.isEmpty())
			throw new JsonException("Template has no blocks!");
		
		switch(version)
		{
			case 1 -> loadV1(jsonBlocks, loadedBlocks);
			case 2 -> loadV2(jsonBlocks, loadedBlocks);
			default -> throw new JsonException(
				"Unknown template version: " + version);
		}
		
		return new AutoBuildTemplate(path, loadedBlocks);
	}
	
	private static void loadV2(WsonArray jsonBlocks,
		LinkedHashMap<BlockPos, String> loadedBlocks) throws JsonException
	{
		for(int i = 0; i < jsonBlocks.size(); i++)
		{
			WsonObject jsonBlock = jsonBlocks.getObject(i);
			try
			{
				WsonArray jsonPos = jsonBlock.getArray("pos");
				BlockPos pos = new BlockPos(jsonPos.getInt(0),
					jsonPos.getInt(1), jsonPos.getInt(2));
				String name = jsonBlock.getString("block", "");
				loadedBlocks.put(pos, name);
				
			}catch(JsonException e)
			{
				throw new JsonException("Entry blocks[" + i + "] is not valid",
					e);
			}
		}
	}
	
	private static void loadV1(WsonArray jsonBlocks,
		LinkedHashMap<BlockPos, String> loadedBlocks) throws JsonException
	{
		for(int i = 0; i < jsonBlocks.size(); i++)
		{
			WsonArray jsonBlock = jsonBlocks.getArray(i);
			try
			{
				BlockPos pos = new BlockPos(jsonBlock.getInt(0),
					jsonBlock.getInt(1), jsonBlock.getInt(2));
				loadedBlocks.put(pos, "");
				
			}catch(JsonException e)
			{
				throw new JsonException("Entry blocks[" + i + "] is not valid",
					e);
			}
		}
	}
	
	public LinkedHashMap<BlockPos, Item> getBlocksToPlace(BlockPos origin,
		Direction direction)
	{
		Direction front = direction;
		Direction left = front.getCounterClockWise();
		LinkedHashMap<BlockPos, Item> blocksToPlace = new LinkedHashMap<>();
		
		blocks
			.forEach((pos, name) -> blocksToPlace.put(
				origin.relative(left, pos.getX()).above(pos.getY())
					.relative(front, pos.getZ()),
				BlockUtils.getBlockFromName(name).asItem()));
		
		return blocksToPlace;
	}
	
	public int size()
	{
		return blocks.size();
	}
	
	public boolean isSelected(FileSetting setting)
	{
		return path != null && path.equals(setting.getSelectedFile());
	}
	
	public String getName()
	{
		return name;
	}
}
