package io.github.srjefers.olivine;

import io.github.srjefers.olivine.bench.BenchConfig;
import io.github.srjefers.olivine.bench.BenchDriver;
import io.github.srjefers.olivine.experiment.Experiment;
import io.github.srjefers.olivine.game.Hooks;
import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Client entry point. */
public final class Olivine implements ClientModInitializer {
	public static final String MOD_ID = "olivine";
	public static final Logger LOG = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitializeClient() {
		// Without its hooks in the game's code Olivine can do nothing, and the game runs as it does without it.
		String noHooks = Hooks.failure();
		if (noHooks == null) {
			LOG.info("Olivine loaded. Hooks: {}", String.join(", ", Hooks.applied()));
		} else {
			LOG.warn("Olivine is inactive: {}", noHooks);
		}
		if (BenchConfig.MODE != BenchConfig.Mode.NONE) {
			BenchDriver.install();
		}
		if (noHooks != null) {
			return;
		}
		Experiment.install();
		Lod.install();
	}
}
