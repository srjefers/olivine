package io.github.srjefers.olivine;

import io.github.srjefers.olivine.bench.BenchConfig;
import io.github.srjefers.olivine.bench.BenchDriver;
import io.github.srjefers.olivine.experiment.Experiment;
import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Client entry point. */
public final class Olivine implements ClientModInitializer {
	public static final String MOD_ID = "olivine";
	public static final Logger LOG = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitializeClient() {
		LOG.info("Olivine loaded.");
		if (BenchConfig.MODE != BenchConfig.Mode.NONE) {
			BenchDriver.install();
		}
		Experiment.install();
		Lod.install();
	}
}
