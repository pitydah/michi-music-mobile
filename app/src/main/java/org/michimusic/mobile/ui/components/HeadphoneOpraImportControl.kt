package org.michimusic.mobile.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import org.michimusic.player.wave2.OpraUnavailableEntry
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalUriHandler
import kotlinx.coroutines.ensureActive
import org.michimusic.player.wave2.OpraLocalCatalog
import org.michimusic.player.wave2.OpraLocalCatalogEntry
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.michimusic.mobile.ui.theme.OnSurfaceVariant
import org.michimusic.player.HeadphoneProfileState
import org.michimusic.player.HeadphoneProfileStore
import org.michimusic.player.peqEffectiveHeadroomDb
import org.michimusic.player.prepareHeadphoneOpraImport
import org.michimusic.player.wave2.OpraCatalogImporter
import org.michimusic.player.wave2.OpraEqProfileRecord

/** Explicit local import of a selected OPRA JSONL profile; never downloads or activates a profile. */
@Composable
internal fun HeadphoneOpraImportControl(store: HeadphoneProfileStore, state: HeadphoneProfileState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var candidate by remember { mutableStateOf<Pair<OpraEqProfileRecord, String>?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var catalog by remember { mutableStateOf<OpraLocalCatalog?>(null) }
    var query by remember { mutableStateOf("") }
    var page by remember { mutableStateOf(0) }
    var showUnavailable by remember { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    val catalogLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !busy) {
            busy = true; candidate = null; catalog = null; query = ""; page = 0; showUnavailable = false; message = null
            scope.launch {
                try {
                    val loaded = withContext(Dispatchers.IO) {
                        val jobContext = coroutineContext
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            val parsed = OpraCatalogImporter.parseLocalCatalog(input) { jobContext.ensureActive() }
                            OpraLocalCatalog.build(parsed) { record, name ->
                                jobContext.ensureActive()
                                prepareHeadphoneOpraImport(record, name) != null
                            }
                        }
                    }
                    if (loaded == null) message = "No fue posible abrir el catálogo."
                    else catalog = loaded
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    message = "Catálogo no leído: archivo inválido o fuera de límites. No se importó ningún perfil."
                } finally { busy = false }
            }
        }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        candidate = null
        message = null
        if (uri != null && !busy) {
            catalog = null; query = ""; page = 0
            busy = true
            scope.launch {
                try {
                    val parsed = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use(OpraCatalogImporter::parseSelectedProfile)
                    }
                    if (parsed != null && prepareHeadphoneOpraImport(parsed.first, parsed.second) != null) candidate = parsed
                    else message = "Perfil incompatible: selecciona un JSONL con un único EQ válido, sin filtros ni parámetros fuera de rango."
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    message = "No fue posible leer el perfil seleccionado."
                } finally {
                    busy = false
                }
            }
        }
    }
    Button(enabled = !busy, onClick = { launcher.launch(arrayOf("application/json", "application/octet-stream", "text/*")) },
        modifier = Modifier.testTag("opra_import_file")) { Text("Importar perfil OPRA (JSONL local)") }
    Text("Archivo con un único perfil EQ y, opcionalmente, sus datos de producto; máximo 128 KiB. No es un catálogo en línea.",
        color = OnSurfaceVariant, fontSize = 11.sp)
    Button(enabled = !busy, onClick = { catalogLauncher.launch(arrayOf("application/json", "application/octet-stream", "text/*")) },
        modifier = Modifier.testTag("opra_import_catalog")) { Text("Explorar catálogo OPRA local (JSONL)") }
    if (busy) Text("Leyendo archivo…", color = OnSurfaceVariant, fontSize = 11.sp)
    catalog?.let { loaded ->
        val logo = remember(context) {
            runCatching {
                val encoded = context.assets.open("licenses/OPRA-logo-landscape.png.b64").bufferedReader().use { it.readText() }
                val bytes = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        }
        if (logo != null) Image(logo, contentDescription = "OPRA", modifier = Modifier.width(144.dp)
            .background(Color.White).padding(4.dp).testTag("opra_catalog_logo"))
        Text("OPRA · Open Profiles for Revealing Audio", fontSize = 12.sp)
        Text("Catálogo comunitario de auriculares y curvas EQ. CC BY-SA 4.0. Solo archivo local, sin descarga automática.",
            color = OnSurfaceVariant, fontSize = 11.sp)
        TextButton(onClick = { uriHandler.openUri("https://github.com/opra-project/OPRA") }) { Text("Proyecto OPRA y atribución") }
        Text("${loaded.entries.size} compatibles; ${loaded.unavailableEntries.size} no importables; ${loaded.excluded} filas inválidas, ambiguas o sin vínculo.", fontSize = 11.sp)
        TextButton(onClick = { showUnavailable = !showUnavailable; page = 0; candidate = null }) {
            Text(if (showUnavailable) "Ver perfiles compatibles" else "Ver perfiles no importables")
        }
        OutlinedTextField(value = query, onValueChange = { query = it.take(128); page = 0; candidate = null },
            label = { Text("Buscar modelo, autor o ajuste") }, singleLine = true,
            modifier = Modifier.testTag("opra_catalog_search"))
        var matches by remember(loaded, query) { mutableStateOf<List<OpraLocalCatalogEntry>?>(null) }
        LaunchedEffect(loaded, query) {
            matches = withContext(Dispatchers.Default) { loaded.search(query) { coroutineContext.ensureActive() } }
        }
        var unavailableMatches by remember(loaded, query) { mutableStateOf<List<OpraUnavailableEntry>?>(null) }
        LaunchedEffect(loaded, query, showUnavailable) {
            if (showUnavailable) unavailableMatches = withContext(Dispatchers.Default) {
                loaded.searchUnavailable(query) { coroutineContext.ensureActive() }
            }
        }
        if (showUnavailable) {
            unavailableMatches?.let { results ->
                val pageSize = 12
                val lastPage = ((results.size - 1).coerceAtLeast(0)) / pageSize
                val current = page.coerceIn(0, lastPage)
                Text("${results.size} no importables · página ${current + 1}/${lastPage + 1}", fontSize = 11.sp)
                results.drop(current * pageSize).take(pageSize).forEach { item ->
                    Text("${item.displayName} · ${item.profile.author} · ${item.profile.details}", fontSize = 12.sp)
                    item.profile.sourceLink?.let { Text(it, color = OnSurfaceVariant, fontSize = 11.sp) }
                    Text("No compatible con los filtros, límites o formato de Michi. No se puede guardar ni activar.",
                        color = OnSurfaceVariant, fontSize = 11.sp)
                }
                TextButton(enabled = current > 0, onClick = { page = current - 1 }) { Text("Anterior") }
                TextButton(enabled = current < lastPage, onClick = { page = current + 1 }) { Text("Siguiente") }
            } ?: Text("Buscando…", fontSize = 11.sp)
        } else matches?.let { results ->
            val pageSize = 12
            val lastPage = ((results.size - 1).coerceAtLeast(0)) / pageSize
            val current = page.coerceIn(0, lastPage)
            Text("${results.size} resultados · página ${current + 1}/${lastPage + 1}", fontSize = 11.sp)
            results.drop(current * pageSize).take(pageSize).forEach { item ->
                TextButton(onClick = { candidate = item.record to item.displayName; message = null }) {
                    Text("${item.displayName} · ${item.record.author} · ${item.record.details}")
                }
            }
            TextButton(enabled = current > 0, onClick = { page = current - 1; candidate = null }) { Text("Anterior") }
            TextButton(enabled = current < lastPage, onClick = { page = current + 1; candidate = null }) { Text("Siguiente") }
        } ?: Text("Buscando…", fontSize = 11.sp)
        TextButton(onClick = { catalog = null; candidate = null; query = ""; page = 0 }) { Text("Cerrar catálogo") }
    }
    candidate?.let { selected ->
        val preview = prepareHeadphoneOpraImport(selected.first, selected.second)
        if (preview != null) {
            Text("${preview.credit.productName} · Autor: ${preview.credit.author}", fontSize = 12.sp)
            Text("${preview.credit.details} · CC BY-SA 4.0", color = OnSurfaceVariant, fontSize = 11.sp)
            Text("${selected.first.bands.size} filtros; preamp original ${preview.requestedPreampDb} dB. Reserva prevista: " +
                "${peqEffectiveHeadroomDb(preview.bands, preview.requestedPreampDb)} dB. Se limita la ganancia por seguridad; no se aplica automáticamente.",
                color = OnSurfaceVariant, fontSize = 11.sp)
            Button(onClick = {
                message = if (store.importOpraProfile(selected.first, selected.second))
                    "Perfil guardado. Confirma nuevamente la salida y activa el perfil para escucharlo."
                else "Perfil rechazado."
                candidate = null
            }, modifier = Modifier.testTag("opra_confirm_import")) { Text("Guardar perfil sin activar") }
            Button(onClick = { candidate = null }) { Text("Cancelar importación") }
        }
    }
    message?.let { Text(it, color = OnSurfaceVariant, fontSize = 11.sp) }
    state.opraCredit?.let { credit ->
        credit.attribution()?.let { attribution ->
            Text(attribution.primaryAuthorCredit, fontSize = 12.sp)
            Text(attribution.secondaryProjectCredit, color = OnSurfaceVariant, fontSize = 11.sp)
            Text("https://creativecommons.org/licenses/by-sa/4.0/ · copia local adaptada" +
                if (credit.modified) " y editada" else "", color = OnSurfaceVariant, fontSize = 11.sp)
            attribution.sourceProfileUrl?.let { Text(it, color = OnSurfaceVariant, fontSize = 11.sp) }
        }
        Text("Preamp original solicitado: ${state.requestedPreampDb} dB. Ganancia PEQ prevista: " +
            "${-peqEffectiveHeadroomDb(state.bands, state.requestedPreampDb)} dB (reserva conservadora, no medición).",
            color = OnSurfaceVariant, fontSize = 11.sp)
    }
}

@Composable
internal fun HeadphonePeqHeadroomAdvisory(bands: List<org.michimusic.player.PeqBand>) {
    var estimate by remember(bands) { mutableStateOf<org.michimusic.player.wave2.Wave2PeqResponseEstimator.Estimate?>(null) }
    LaunchedEffect(bands) {
        delay(180) // coalesce rapid slider writes, never run the analysis in queueInput
        estimate = withContext(Dispatchers.Default) {
            runCatching { org.michimusic.player.wave2.Wave2PeqResponseEstimator.estimate(bands, 48_000, 512) }.getOrNull()
        }
    }
    estimate?.let {
        Text("Pico espectral calculado a 48 kHz: ${String.format(java.util.Locale.forLanguageTag("es-CL"), "%.1f dB", it.peakBoostDbSampled)}. " +
            "Solo orientativo; no reduce la reserva del motor ni mide picos transitorios.",
            fontSize = 11.sp, color = OnSurfaceVariant, modifier = Modifier.testTag("peq_sampled_headroom"))
    }
}
