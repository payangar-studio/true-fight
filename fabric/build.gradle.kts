plugins {
    id("mod.fabric")
}

repositories {
    // FIXME: fake (spike) - Player Animation Library.
    maven("https://repo.redlance.org/public")
}

dependencies {
    // The mod's own fabric dependencies.
    implementation("com.zigythebird.playeranim:PlayerAnimationLibFabric:1.2.9+mc.26.3")
}
