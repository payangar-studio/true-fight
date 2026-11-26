package com.payangar.truefight.fabric.client;

import com.payangar.truefight.CommonEntrypoint;
import com.payangar.truefight.client.ClientEntrypoint;
import com.payangar.truefight.vendor.network.FabricNetworkClient;
import net.fabricmc.api.ClientModInitializer;

/** Fabric's client entrypoint, named in the generated fabric.mod.json. */
public final class FabricClientEntrypoint implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        FabricNetworkClient.register(CommonEntrypoint.NETWORK);
        ClientEntrypoint.init();
    }
}
