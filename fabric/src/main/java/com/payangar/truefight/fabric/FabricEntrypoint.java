package com.payangar.truefight.fabric;

import com.payangar.truefight.CommonEntrypoint;
import com.payangar.truefight.vendor.network.FabricNetwork;
import net.fabricmc.api.ModInitializer;

/** Fabric's entrypoint, named in the generated fabric.mod.json. */
public final class FabricEntrypoint implements ModInitializer {
    @Override
    public void onInitialize() {
        FabricNetwork.register(CommonEntrypoint.NETWORK);
        CommonEntrypoint.init();
    }
}
