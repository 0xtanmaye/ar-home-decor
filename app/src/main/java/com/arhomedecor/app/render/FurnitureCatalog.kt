package com.arhomedecor.app.render

/**
 * A piece of furniture the app offers. The model's origin is on the floor at the centre of its
 * footprint, and its size is its real one: [width] (x), [depth] (z) and [height] (y) in metres,
 * as tools/fetch-furniture.py measured them.
 */
class FurnitureModel(val id: String, val name: String, val width: Float, val depth: Float, val height: Float) {
    val modelAsset get() = "models/furniture/$id.glb"
    val pictureAsset get() = "models/furniture/$id.png"
}

/**
 * Every piece on offer. Session recordings refer to pieces by their place in this list, so add
 * new ones at the end.
 */
val FURNITURE_CATALOG = listOf(
    FurnitureModel("sofa_02", "Tufted sofa", 1.807f, 0.818f, 0.709f),
    FurnitureModel("sofa_03", "Classic sofa", 2.731f, 0.925f, 1.118f),
    FurnitureModel("mid_century_lounge_chair", "Lounge chair", 1.009f, 1.190f, 1.169f),
    FurnitureModel("modern_arm_chair_01", "Armchair", 0.820f, 0.987f, 1.023f),
    FurnitureModel("modern_coffee_table_01", "Coffee table", 0.600f, 1.202f, 0.390f),
    FurnitureModel("modern_wooden_cabinet", "TV cabinet", 2.440f, 0.520f, 0.680f),
    FurnitureModel("wooden_table_02", "Dining table", 1.134f, 0.706f, 0.800f),
    FurnitureModel("dining_chair_02", "Dining chair", 0.434f, 0.576f, 0.973f),
    FurnitureModel("wooden_display_shelves_01", "Display shelves", 0.372f, 1.078f, 1.556f),
    FurnitureModel("side_table_01", "Side table", 0.550f, 0.450f, 0.551f),
    FurnitureModel("GothicBed_01", "Gothic bed", 1.494f, 2.040f, 1.534f),
    FurnitureModel("potted_plant_02", "Potted plant", 0.701f, 0.657f, 0.841f),
)
