package com.arhomedecor.app.ar

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.arhomedecor.app.render.FURNITURE_CATALOG
import com.arhomedecor.app.render.FurnitureModel
import com.arhomedecor.app.render.PAINT_COLORS
import com.arhomedecor.app.render.PaintPattern
import java.util.Locale
import kotlin.math.PI
import kotlin.math.roundToInt

private val PanelBackground = Color(0x99000000)

/** Chosen to go back to the catalogue without choosing a piece. */
private const val NO_FURNITURE = -1

/**
 * Controls over the camera view: what to do (hint), the catalogue or colours for the current mode,
 * and the modes at the bottom; view options and, when switched on, measurements at the top.
 * Only the controls take touches; taps anywhere else reach the AR view.
 */
@Composable
fun ArOverlay(
    status: ArStatus,
    cubeEdgeCentimetres: Int,
    onModeChange: (PlacementMode) -> Unit,
    onClearWalls: () -> Unit,
    onMarkProblem: () -> Unit,
    onChooseFurniture: (Int) -> Unit,
    onTurnFurniture: (Float) -> Unit,
    onRemoveFurniture: () -> Unit,
    onChoosePaint: (color: Int, pattern: Int) -> Unit,
    onRemovePaint: () -> Unit,
    onShowGrids: (Boolean) -> Unit,
) {
    var showMeasurements by rememberSaveable { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(vertical = 12.dp),
    ) {
        Column(Modifier.align(Alignment.TopStart).padding(horizontal = 12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeChip("Grids", status.gridsVisible) { onShowGrids(!status.gridsVisible) }
                ModeChip("Measurements", showMeasurements) { showMeasurements = !showMeasurements }
                if (status.devTools && status.playback == null) ActionChip("Mark problem", onMarkProblem)
            }
            if (showMeasurements) Measurements(status)
        }

        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = hintFor(status, cubeEdgeCentimetres),
                color = Color.White,
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .background(PanelBackground, RoundedCornerShape(12.dp))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            )
            when (status.mode) {
                PlacementMode.FURNITURE -> FurnitureControls(status, onChooseFurniture, onTurnFurniture, onRemoveFurniture)
                PlacementMode.PAINT -> PaintControls(status, onChoosePaint, onRemovePaint)
                PlacementMode.WALL -> if (status.markedWalls > 0 || status.wallStartPlaced) ActionChip("Clear walls", onClearWalls)
                PlacementMode.CUBE -> Unit
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeChip("Furniture", status.mode == PlacementMode.FURNITURE) { onModeChange(PlacementMode.FURNITURE) }
                ModeChip("Paint", status.mode == PlacementMode.PAINT) { onModeChange(PlacementMode.PAINT) }
                ModeChip("Mark wall", status.mode == PlacementMode.WALL) { onModeChange(PlacementMode.WALL) }
                ModeChip("Cube", status.mode == PlacementMode.CUBE) { onModeChange(PlacementMode.CUBE) }
            }
        }
    }
}

/** The catalogue or, while a piece is selected, just its size and buttons, to leave the room in view. */
@Composable
private fun FurnitureControls(status: ArStatus, onChoose: (Int) -> Unit, onTurn: (Float) -> Unit, onRemove: () -> Unit) {
    status.selectedFurniture?.let { selected ->
        Row(
            Modifier.padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier
                    .background(PanelBackground, RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Text(selected.name, color = Color.White, style = MaterialTheme.typography.labelLarge)
                Text(sizeLabel(selected), color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
            ActionChip("Turn") { onTurn((PI / 4).toFloat()) }
            ActionChip("Remove", onRemove)
            ActionChip("Done") { onChoose(NO_FURNITURE) }
        }
        return
    }
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(FURNITURE_CATALOG) { index, model ->
            FurnitureCard(model, chosen = model == status.chosenFurniture) { onChoose(index) }
        }
    }
}

@Composable
private fun FurnitureCard(model: FurnitureModel, chosen: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    val picture = remember(model) {
        context.assets.open(model.pictureAsset).use { BitmapFactory.decodeStream(it) }.asImageBitmap()
    }
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier
            .width(104.dp)
            .clip(shape)
            .background(Color(0xF2FFFFFF))
            .border(3.dp, if (chosen) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
            .clickable(onClick = onClick)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(picture, contentDescription = null, modifier = Modifier.size(80.dp))
        Text(model.name, color = Color.Black, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        Text(sizeLabel(model), color = Color.DarkGray, fontSize = 10.sp, maxLines = 1)
    }
}

/** Width x depth x height, e.g. "181×82×71 cm". */
private fun sizeLabel(model: FurnitureModel): String =
    listOf(model.width, model.depth, model.height).joinToString("×") { (it * 100).roundToInt().toString() } + " cm"

@Composable
private fun PaintControls(status: ArStatus, onChoose: (color: Int, pattern: Int) -> Unit, onRemove: () -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        itemsIndexed(PaintPattern.entries) { index, pattern ->
            ModeChip(pattern.label, index == status.paintPattern) { onChoose(status.paintColor, index) }
        }
        if (status.paintedWalls > 0) item { ActionChip("Remove paint", onRemove) }
    }
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        itemsIndexed(PAINT_COLORS) { index, color ->
            val chosen = index == status.paintColor
            Column(
                Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(PanelBackground)
                    .clickable { onChoose(index, status.paintPattern) }
                    .padding(8.dp)
                    .width(64.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .size(44.dp)
                        .background(Color(0xFF000000 or color.rgb.toLong()), CircleShape)
                        .border(if (chosen) 4.dp else 1.dp, Color.White, CircleShape),
                )
                Text(color.name, color = Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
    }
}

/** How well tracking and the detected surfaces match the real room. */
@Composable
private fun Measurements(status: ArStatus) {
    Column(
        Modifier
            .background(PanelBackground, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        DebugLine("FPS", status.fps.toString())
        DebugLine("Tracking", trackingLabel(status))
        DebugLine("Floors", status.floors.toString())
        DebugLine("Surfaces", status.raisedSurfaces.toString())
        DebugLine("Walls", "${status.walls} detected, ${status.markedWalls} marked")
        DebugLine(
            "Height",
            status.cameraHeightMetres?.let { String.format(Locale.US, "%.2f m above floor", it) } ?: "-",
        )
        DebugLine("Depth", if (status.depthActive) "on" else "off")
        DebugLine("Floor fit", fitLabel(status.floorOffsetMetres, status.floorFitInliers))
        DebugLine("Wall fit", fitLabel(status.wallOffsetMetres, status.wallFitInliers))
        DebugLine(
            "Cube",
            status.cubeDistanceMetres?.let { String.format(Locale.US, "%.2f m away", it) } ?: "not placed",
        )
        if (status.devTools) DebugLine("Session", sessionLabel(status))
    }
}

@Composable
private fun ActionChip(label: String, onClick: () -> Unit) {
    AssistChip(
        onClick = onClick,
        label = { Text(label) },
        colors = AssistChipDefaults.assistChipColors(
            containerColor = PanelBackground,
            labelColor = Color.White,
        ),
    )
}

@Composable
private fun ModeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = PanelBackground,
            labelColor = Color.White,
            selectedContainerColor = Color.White,
            selectedLabelColor = Color.Black,
        ),
    )
}

/** e.g. "+1.2 cm (87% on surface)": the share shows how much of the view saw the surface itself. */
private fun fitLabel(offsetMetres: Float?, inliers: Float?): String {
    if (offsetMetres == null) return "-"
    val share = inliers?.let { String.format(Locale.US, " (%d%% on surface)", (it * 100).toInt()) } ?: ""
    return String.format(Locale.US, "%+.1f cm%s", offsetMetres * 100, share)
}

@Composable
private fun DebugLine(label: String, value: String) {
    Text(
        text = "${label.padEnd(10)}$value",
        color = Color.White,
        fontFamily = FontFamily.Monospace,
        fontSize = 13.sp,
    )
}
