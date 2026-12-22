package io.github.srjefers.olivine.game;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * Block states by name, for the files. The game's number for a state
 * changes between versions and between sets of mods, so the files keep
 * "namespace:path[key=value,...]" instead, and the number is looked up
 * again when the file is read.
 *
 * <p>A block that no longer exists is read as stone, so that the land keeps
 * its shape; a property that no longer exists, or a value it no longer
 * takes, keeps the block's default for it. Each name is reported once.
 *
 * <p>The I/O thread only: the maps here take no lock.
 */
public final class StateNames {
	private final String[] names = new String[Block.BLOCK_STATE_REGISTRY.size()];
	private final Map<String, Integer> numbers = new HashMap<>();
	/** Names read that the game does not know, or knows only in part, since the last call of {@link #takeUnknown}. */
	private final Map<String, String> unknown = new HashMap<>();
	private final int standIn = Block.BLOCK_STATE_REGISTRY.getId(Blocks.STONE.defaultBlockState());

	/** The name of a state, from its number. */
	public String name(int state) {
		String name = this.names[state];
		if (name == null) {
			BlockState blockState = Block.BLOCK_STATE_REGISTRY.byId(state);
			name = blockState == null ? "minecraft:air" : nameOf(blockState);
			this.names[state] = name;
		}
		return name;
	}

	private static String nameOf(BlockState state) {
		String block = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
		if (state.getProperties().isEmpty()) {
			return block;
		}
		return block + state.getValues()
			.map(value -> value.property().getName() + "=" + value.valueName())
			.collect(Collectors.joining(",", "[", "]"));
	}

	/** The number of a state, from its name. */
	public int number(String name) {
		Integer known = this.numbers.get(name);
		if (known == null) {
			known = this.parse(name);
			this.numbers.put(name, known);
		}
		return known;
	}

	private int parse(String name) {
		int bracket = name.indexOf('[');
		String blockName = bracket < 0 ? name : name.substring(0, bracket);
		Identifier id = Identifier.tryParse(blockName);
		if (id == null || !BuiltInRegistries.BLOCK.containsKey(id)) {
			this.unknown.put(name, "no such block; drawn as stone");
			return this.standIn;
		}
		Block block = BuiltInRegistries.BLOCK.getValue(id);
		BlockState state = block.defaultBlockState();
		if (bracket >= 0 && name.endsWith("]")) {
			for (String pair : name.substring(bracket + 1, name.length() - 1).split(",")) {
				int equals = pair.indexOf('=');
				Property<?> property = equals < 0 ? null : block.getStateDefinition().getProperty(pair.substring(0, equals));
				BlockState with = property == null ? null : with(state, property, pair.substring(equals + 1));
				if (with == null) {
					this.unknown.put(name, "the block has no " + pair + "; its default is kept");
				} else {
					state = with;
				}
			}
		}
		return Block.BLOCK_STATE_REGISTRY.getId(state);
	}

	private static <T extends Comparable<T>> BlockState with(BlockState state, Property<T> property, String value) {
		Optional<T> parsed = property.getValue(value);
		return parsed.map(v -> state.setValue(property, v)).orElse(null);
	}

	/** The names read that the game did not know, with what was done, since the last call; then forgets them. */
	public Map<String, String> takeUnknown() {
		Map<String, String> out = new HashMap<>(this.unknown);
		this.unknown.clear();
		return out;
	}
}
