plugins {
    id("dev.kikugie.stonecutter")
}

stonecutter active "1.21.1"

stonecutter parameters {
    swaps["mod_version"] = "\"${node.project.property("mod.version")}\";"
    swaps["minecraft"] = "\"${node.metadata.version}\";"
    constants["release"] = true
    val hdr = node.project.findProperty("deps.hdr_mod")?.toString()?.isNotBlank() == true
    constants["hdr"] = hdr
    constants["legacy_hdr"] = hdr && current.parsed < "26.1"
    constants["renderpearl"] = current.parsed >= "26.3"
    constants["sdl"] = current.parsed >= "26.3"
    constants["pass_layout"] = current.parsed >= "26.4"
    constants["mc_26_1_2"] = node.metadata.version == "26.1.2"
    dependencies["fapi"] = node.project.property("deps.fabric_api") as String

    replacements {
        string(current.parsed >= "1.21.11") {
            replace("ResourceLocation", "Identifier")
        }

        string(current.parsed >= "26.1") {
            replace("classTweaker v2 named", "classTweaker v2 official")
        }
    }
}
