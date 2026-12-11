package com.arhomedecor.app.render

import android.content.Context
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider

/** Loads binary glTF (.glb) models from app assets. Models are authored in metres. */
class ModelLoader(private val engine: Engine) {
    private val materialProvider = UbershaderProvider(engine)
    private val assetLoader = AssetLoader(engine, materialProvider, EntityManager.get())
    private val resourceLoader = ResourceLoader(engine)

    fun loadGlb(context: Context, assetPath: String): FilamentAsset {
        val asset = checkNotNull(assetLoader.createAsset(context.readAssetToDirectBuffer(assetPath))) {
            "Could not parse $assetPath"
        }
        resourceLoader.loadResources(asset)
        asset.releaseSourceData()
        return asset
    }

    /**
     * Starts loading a model whose textures are decoded in the background. Call asyncUpdateLoad()
     * on the returned loader every frame until its progress reaches 1, then destroy it.
     */
    fun beginLoad(context: Context, assetPath: String): Pair<FilamentAsset, ResourceLoader> {
        val asset = checkNotNull(assetLoader.createAsset(context.readAssetToDirectBuffer(assetPath))) {
            "Could not parse $assetPath"
        }
        val resources = ResourceLoader(engine)
        resources.asyncBeginLoad(asset)
        return asset to resources
    }

    fun destroyAsset(asset: FilamentAsset) {
        assetLoader.destroyAsset(asset)
    }

    fun destroy() {
        resourceLoader.destroy()
        assetLoader.destroy()
        materialProvider.destroyMaterials()
        materialProvider.destroy()
    }
}
