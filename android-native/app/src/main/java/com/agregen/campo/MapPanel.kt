package com.agregen.campo

import android.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon

/** Imagen satelital de Esri (la misma capa base que usa AgRegen web). */
val EsriImagery = object : OnlineTileSourceBase(
    "EsriWorldImagery", 1, 19, 256, ".jpg",
    arrayOf("https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/"),
    "Tiles © Esri",
) {
    override fun getTileURLString(index: Long): String =
        baseUrl + MapTileIndex.getZoom(index) + "/" + MapTileIndex.getY(index) + "/" + MapTileIndex.getX(index)
}

data class MapPoint(val lat: Double, val lon: Double, val label: String, val done: Boolean, val id: String = "")

/** Mapa con el contorno de la parcela, puntos de muestreo y la ubicación actual. */
@Composable
fun MapPanel(
    polygon: List<GeoPoint>,
    center: GeoPoint?,
    points: List<MapPoint> = emptyList(),
    me: GeoPoint? = null,
    modifier: Modifier = Modifier,
    onPointClick: ((MapPoint) -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val map = remember {
        MapView(ctx).apply {
            setTileSource(EsriImagery)
            setMultiTouchControls(true)
            zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
            minZoomLevel = 3.0
            maxZoomLevel = 19.0
            tag = false
        }
    }
    DisposableEffect(Unit) {
        map.onResume()
        onDispose { map.onPause(); map.onDetach() }
    }
    AndroidView(factory = { map }, modifier = modifier, update = { mv ->
        mv.overlays.clear()
        if (polygon.size >= 3) {
            mv.overlays.add(Polygon(mv).apply {
                setPoints(polygon + polygon.first())
                outlinePaint.color = Color.rgb(250, 204, 21)
                outlinePaint.strokeWidth = 5f
                fillPaint.color = Color.argb(40, 250, 204, 21)
            })
        }
        for (p in points) {
            mv.overlays.add(Marker(mv).apply {
                position = GeoPoint(p.lat, p.lon)
                title = p.label
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                icon = icon?.mutate()?.apply { setTint(if (p.done) Color.rgb(22, 163, 74) else Color.rgb(234, 88, 12)) }
                setOnMarkerClickListener { _, _ ->
                    if (onPointClick != null) onPointClick(p) else showInfoWindow(); true
                }
            })
        }
        if (me != null) {
            mv.overlays.add(Marker(mv).apply {
                position = me
                title = "Mi ubicación"
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                icon = icon?.mutate()?.apply { setTint(Color.rgb(37, 99, 235)) }
                setOnMarkerClickListener { _, _ -> true }
            })
        }
        if (mv.tag != true) {
            val all = polygon + points.map { GeoPoint(it.lat, it.lon) }
            mv.post {
                if (all.size >= 2) {
                    val box = BoundingBox.fromGeoPoints(all)
                    mv.zoomToBoundingBox(box.increaseByScale(1.3f), false, 24)
                } else {
                    mv.controller.setZoom(16.0)
                    (center ?: all.firstOrNull() ?: me)?.let { mv.controller.setCenter(it) }
                }
            }
            if (all.isNotEmpty() || center != null) mv.tag = true
        }
        mv.invalidate()
    })
}

/** Convierte polygonCoordinates ([[lat, lng], ...]) en puntos del mapa. */
fun polygonOf(raw: Any?): List<GeoPoint> {
    val arr = raw as? org.json.JSONArray ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        val p = arr.optJSONArray(i) ?: return@mapNotNull null
        val lat = p.optDouble(0, Double.NaN); val lon = p.optDouble(1, Double.NaN)
        if (lat.isNaN() || lon.isNaN()) null else GeoPoint(lat, lon)
    }
}
