package io.github.srjefers.olivine;

import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Client entry point. In phase 0 it only reports that the mod was loaded. */
public final class Olivine implements ClientModInitializer {
	public static final String MOD_ID = "olivine";
	public static final Logger LOG = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitializeClient() {
		LOG.info("Olivine loaded. Nothing is drawn yet.");
	}
}
