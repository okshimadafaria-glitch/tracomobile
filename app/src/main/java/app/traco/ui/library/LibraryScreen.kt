package app.traco.ui.library

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.traco.core.doc.PageSize
import app.traco.core.doc.PaperType
import app.traco.data.LibraryRepository
import app.traco.data.Notebook
import app.traco.data.SortOrder
import app.traco.settings.AppSettings
import app.traco.ui.components.TracoIcons
import app.traco.ui.settings.SettingsDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

val CoverColors = listOf(
    0xFF1F2330, 0xFF3F5AE0, 0xFF1E3A5F, 0xFF166534, 0xFF991B1B,
    0xFFB45309, 0xFF5B21B6, 0xFF0E7490, 0xFF475569, 0xFFD8D3C8,
).map { it.toInt() }

private sealed class NavSection(val title: String) {
    data object All : NavSection("Documentos")
    data object Recents : NavSection("Recentes")
    data object Favorites : NavSection("Favoritos")
    data object Pdfs : NavSection("PDFs Importados")
    data object Trash : NavSection("Lixeira")
    data class Folder(val name: String) : NavSection(name)
}

@Composable
fun LibraryScreen(repo: LibraryRepository, settings: AppSettings, onOpen: (String) -> Unit) {
    var section by remember { mutableStateOf<NavSection>(NavSection.All) }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(SortOrder.MODIFIED) }
    var sortMenu by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var creatingFolder by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Notebook?>(null) }
    var movingFolder by remember { mutableStateOf<Notebook?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val pickPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        status = "Importando documento PDF…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val name = displayName(context, uri)?.removeSuffix(".pdf")?.removeSuffix(".PDF") ?: "PDF importado"
                    val targetFolder = (section as? NavSection.Folder)?.name ?: ""
                    repo.importPdf(name, CoverColors[0]) { dest ->
                        val input = context.contentResolver.openInputStream(uri) ?: error("não foi possível ler o arquivo")
                        input.use { inp -> dest.outputStream().use { inp.copyTo(it) } }
                    }.copy(folder = targetFolder)
                } catch (e: Throwable) {
                    e
                }
            }
            if (result is Notebook) {
                status = null
                repo.add(result)
                onOpen(result.id)
            } else {
                status = "Não foi possível importar: ${(result as Throwable).message ?: "PDF inválido"}"
            }
        }
    }

    val activeNotebooks = repo.notebooks.filter { it.trashedAt == null }
    val totalPages = activeNotebooks.sumOf { it.pages.size }
    val recentThree = remember(activeNotebooks.size, repo.notebooks.toList()) {
        activeNotebooks.sortedByDescending { it.updatedAt }.take(3)
    }

    val visible = repo.notebooks
        .filter { nb ->
            when (val s = section) {
                NavSection.All -> nb.trashedAt == null
                NavSection.Recents -> nb.trashedAt == null
                NavSection.Favorites -> nb.trashedAt == null && nb.favorite
                NavSection.Pdfs -> nb.trashedAt == null && nb.pdfFile != null
                NavSection.Trash -> nb.trashedAt != null
                is NavSection.Folder -> nb.trashedAt == null && nb.folder == s.name
            }
        }
        .filter { query.isBlank() || it.title.contains(query.trim(), ignoreCase = true) || it.folder.contains(query.trim(), ignoreCase = true) }
        .let { list ->
            if (section == NavSection.Recents) {
                list.sortedByDescending { it.updatedAt }.take(12)
            } else {
                when (sort) {
                    SortOrder.MODIFIED -> list.sortedByDescending { it.updatedAt }
                    SortOrder.CREATED -> list.sortedByDescending { it.createdAt }
                    SortOrder.NAME -> list.sortedBy { it.title.lowercase() }
                }
            }
        }

    fun quickCreateNote() {
        val folder = (section as? NavSection.Folder)?.name ?: ""
        val num = activeNotebooks.size + 1
        val nb = repo.create("Nota rápida $num", CoverColors[0], PaperType.LINED, PageSize.A4, folder)
        onOpen(nb.id)
    }

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val wideTablet = maxWidth >= 720.dp

            Row(Modifier.fillMaxSize()) {
                // Barra Lateral de Navegação (estilo Goodnotes / Notability no tablet)
                if (wideTablet) {
                    LibrarySidebar(
                        section = section,
                        folders = repo.folders,
                        activeCount = activeNotebooks.size,
                        favoritesCount = activeNotebooks.count { it.favorite },
                        pdfCount = activeNotebooks.count { it.pdfFile != null },
                        trashCount = repo.notebooks.count { it.trashedAt != null },
                        totalPages = totalPages,
                        folderCount = { name -> activeNotebooks.count { it.folder == name } },
                        onSelectSection = { section = it },
                        onNewFolder = { creatingFolder = true },
                        onDeleteFolder = { name ->
                            if (section == NavSection.Folder(name)) section = NavSection.All
                            repo.removeFolder(name)
                        },
                        onOpenSettings = { showSettings = true },
                    )
                    Box(Modifier.fillMaxHeight().width(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
                }

                // Painel Principal da Biblioteca
                Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal = if (wideTablet) 28.dp else 18.dp)) {
                    // Cabeçalho
                    Row(
                        Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(section.title, style = MaterialTheme.typography.headlineSmall)
                            Text(
                                "${visible.size} ${if (visible.size == 1) "item" else "itens"} · $totalPages páginas no acervo",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        SearchField(query, { query = it }, Modifier.width(if (wideTablet) 260.dp else 180.dp))
                        Spacer(Modifier.width(6.dp))
                        Box {
                            TextButton(onClick = { sortMenu = true }) { Text(sort.label) }
                            DropdownMenu(sortMenu, { sortMenu = false }) {
                                SortOrder.entries.forEach { o ->
                                    DropdownMenuItem(
                                        text = { Text("Ordenar por ${o.label.lowercase()}") },
                                        onClick = { sort = o; sortMenu = false },
                                    )
                                }
                            }
                        }
                        if (!wideTablet) {
                            IconButton(onClick = { showSettings = true }) {
                                Icon(TracoIcons.Settings, "Configurações")
                            }
                        }
                    }

                    // Filtros compactos caso esteja em retrato estreito
                    if (!wideTablet) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(NavSection.All, NavSection.Recents, NavSection.Favorites, NavSection.Pdfs, NavSection.Trash).forEach { s ->
                                FilterChip(selected = section == s, onClick = { section = s }, label = { Text(s.title) })
                            }
                            repo.folders.forEach { f ->
                                FilterChip(selected = section == NavSection.Folder(f), onClick = { section = NavSection.Folder(f) }, label = { Text(f) })
                            }
                            FilterChip(selected = false, onClick = { creatingFolder = true }, label = { Text("+ Pasta") })
                        }
                    }

                    status?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(bottom = 8.dp))
                    }

                    if (section == NavSection.Trash && visible.isNotEmpty()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Itens na lixeira são removidos definitivamente após 30 dias.",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { repo.emptyTrash() }) { Text("Esvaziar lixeira") }
                        }
                    }

                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(156.dp),
                        contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
                        horizontalArrangement = Arrangement.spacedBy(22.dp),
                        verticalArrangement = Arrangement.spacedBy(24.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        // Faixa de Ações Rápidas no topo
                        if (section != NavSection.Trash && query.isBlank()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                QuickActionStrip(
                                    onQuickNote = { quickCreateNote() },
                                    onNewNotebook = { creating = true },
                                    onImportPdf = { pickPdf.launch(arrayOf("application/pdf")) },
                                    onNewFolder = { creatingFolder = true },
                                    onOpenTimer = { showSettings = true },
                                )
                            }
                        }

                        // Seção "Continuar escrevendo" (últimos editados)
                        if (section == NavSection.All && query.isBlank() && recentThree.isNotEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                ContinueWritingSection(recentThree, onOpen = onOpen)
                            }
                        }

                        // Cabeçalho da grade
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text(
                                if (section == NavSection.All) "Todos os Cadernos" else section.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }

                        if (visible.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                EmptyStateBox(
                                    inTrash = section == NavSection.Trash,
                                    onCreate = { creating = true },
                                )
                            }
                        } else {
                            items(visible, key = { it.id }) { nb ->
                                NotebookTile(
                                    nb = nb,
                                    inTrash = section == NavSection.Trash,
                                    onOpen = { if (nb.trashedAt == null) onOpen(nb.id) },
                                    onRename = { renaming = nb },
                                    onMoveFolder = { movingFolder = nb },
                                    repo = repo,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (creating) {
        val defaultFolder = (section as? NavSection.Folder)?.name ?: ""
        NewNotebookDialog(
            folders = repo.folders,
            initialFolder = defaultFolder,
            defaultTone = settings.paperTone,
            onDismiss = { creating = false },
            onCreate = { title, color, paper, size, folder, landscape, initialPages, tone ->
                creating = false
                onOpen(repo.create(title, color, paper, size, folder, landscape, initialPages, tone).id)
            },
        )
    }
    if (creatingFolder) {
        FolderNameDialog(
            onDismiss = { creatingFolder = false },
            onConfirm = { name ->
                creatingFolder = false
                if (name.isNotBlank()) {
                    repo.addFolder(name)
                    section = NavSection.Folder(name.trim())
                }
            },
        )
    }
    movingFolder?.let { nb ->
        MoveToFolderDialog(
            currentFolder = nb.folder,
            folders = repo.folders,
            onDismiss = { movingFolder = null },
            onPick = { f -> repo.setFolder(nb.id, f); movingFolder = null },
        )
    }
    renaming?.let { nb ->
        RenameDialog(nb.title, onDismiss = { renaming = null }, onConfirm = { repo.rename(nb.id, it); renaming = null })
    }
    if (showSettings) SettingsDialog(settings) { showSettings = false }
}

@Composable
private fun LibrarySidebar(
    section: NavSection,
    folders: List<String>,
    activeCount: Int,
    favoritesCount: Int,
    pdfCount: Int,
    trashCount: Int,
    totalPages: Int,
    folderCount: (String) -> Int,
    onSelectSection: (NavSection) -> Unit,
    onNewFolder: () -> Unit,
    onDeleteFolder: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(
        Modifier
            .width(236.dp)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 14.dp, vertical = 18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            app.traco.ui.components.TracoBrandLogo(size = 34.dp)
            Spacer(Modifier.width(10.dp))
            Column {
                Text("Traço", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                Text("$activeCount cadernos · $totalPages pág.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Spacer(Modifier.height(18.dp))

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            SidebarItem("Documentos", TracoIcons.Library, activeCount, section == NavSection.All) { onSelectSection(NavSection.All) }
            SidebarItem("Recentes", TracoIcons.Timer, null, section == NavSection.Recents) { onSelectSection(NavSection.Recents) }
            SidebarItem("Favoritos", TracoIcons.Shapes, favoritesCount, section == NavSection.Favorites) { onSelectSection(NavSection.Favorites) }
            SidebarItem("PDFs Importados", TracoIcons.AddPage, pdfCount, section == NavSection.Pdfs) { onSelectSection(NavSection.Pdfs) }
            SidebarItem("Lixeira", TracoIcons.Trash, trashCount, section == NavSection.Trash) { onSelectSection(NavSection.Trash) }

            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "PASTAS E DISCIPLINAS",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "+ Nova",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onNewFolder).padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }

            if (folders.isEmpty()) {
                Text(
                    "Crie pastas para separar aulas, matérias ou projetos.",
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                )
            } else {
                folders.forEach { fname ->
                    val sel = section == NavSection.Folder(fname)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (sel) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                            .clickable { onSelectSection(NavSection.Folder(fname)) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                        Spacer(Modifier.width(10.dp))
                        Text(
                            fname,
                            fontSize = 13.sp,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (sel) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "${folderCount(fname)}",
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "×",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 6.dp).clip(CircleShape).clickable { onDeleteFolder(fname) }.padding(horizontal = 4.dp),
                        )
                    }
                }
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 10.dp))

        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                .clickable(onClick = onOpenSettings)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(TracoIcons.Settings, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurface)
            Column(Modifier.weight(1f)) {
                Text("Configurações", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                Text("Caneta, palma e cronômetro", fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun SidebarItem(label: String, icon: ImageVector, count: Int?, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            null,
            Modifier.size(18.dp),
            tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            fontSize = 13.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (count != null && count > 0) {
            Text("$count", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun QuickActionStrip(
    onQuickNote: () -> Unit,
    onNewNotebook: () -> Unit,
    onImportPdf: () -> Unit,
    onNewFolder: () -> Unit,
    onOpenTimer: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        QuickActionCard(
            title = "Nota Rápida",
            subtitle = "Abrir folha A4 em 1 toque",
            icon = TracoIcons.WriteTool,
            highlighted = true,
            onClick = onQuickNote,
        )
        QuickActionCard(
            title = "Novo Caderno",
            subtitle = "Capa, pauta e tamanho",
            icon = TracoIcons.AddPage,
            highlighted = false,
            onClick = onNewNotebook,
        )
        QuickActionCard(
            title = "Importar PDF",
            subtitle = "Apostilas, slides e livros",
            icon = TracoIcons.Export,
            highlighted = false,
            onClick = onImportPdf,
        )
        QuickActionCard(
            title = "Nova Pasta",
            subtitle = "Organizar disciplinas",
            icon = TracoIcons.Library,
            highlighted = false,
            onClick = onNewFolder,
        )
        QuickActionCard(
            title = "Cronômetro",
            subtitle = "Dinâmicas de aula",
            icon = TracoIcons.Timer,
            highlighted = false,
            onClick = onOpenTimer,
        )
    }
}

@Composable
private fun QuickActionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface
    val fg = if (highlighted) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    val sub = if (highlighted) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.80f) else MaterialTheme.colorScheme.onSurfaceVariant

    Row(
        Modifier
            .width(198.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .then(if (!highlighted) Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp)) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (highlighted) Color.White.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(19.dp), tint = fg)
        }
        Column {
            Text(title, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1)
            Text(subtitle, fontSize = 11.sp, color = sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ContinueWritingSection(recent: List<Notebook>, onOpen: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Continuar de onde parou",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            recent.forEach { nb ->
                Row(
                    Modifier
                        .width(275.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                        .clickable { onOpen(nb.id) }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier
                            .size(42.dp, 54.dp)
                            .clip(RoundedCornerShape(topStart = 3.dp, bottomStart = 3.dp, topEnd = 7.dp, bottomEnd = 7.dp))
                            .background(Color(nb.color)),
                    ) {
                        Box(Modifier.fillMaxHeight().width(6.dp).background(Color.Black.copy(alpha = 0.18f)))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(nb.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "Pág. ${(nb.lastPage + 1).coerceAtMost(nb.pages.size)} de ${nb.pages.size}" +
                                if (nb.folder.isNotEmpty()) " · ${nb.folder}" else "",
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                        Text(
                            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(nb.updatedAt)),
                            fontSize = 10.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyStateBox(inTrash: Boolean, onCreate: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            if (inTrash) "A lixeira está vazia" else "Nenhum caderno nesta visualização",
            style = MaterialTheme.typography.titleMedium,
        )
        if (!inTrash) {
            TextButton(onClick = onCreate) { Text("+ Criar novo caderno") }
        }
    }
}

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit, modifier: Modifier) {
    Row(
        modifier
            .height(38.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(11.dp))
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Search, null, Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(7.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text("Buscar caderno ou pasta…", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, maxLines = 1)
            }
            BasicTextField(
                value,
                onChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private fun displayName(context: Context, uri: Uri): String? =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NotebookTile(
    nb: Notebook,
    inTrash: Boolean,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onMoveFolder: () -> Unit,
    repo: LibraryRepository,
) {
    var menu by remember { mutableStateOf(false) }
    val cover = Color(nb.color)
    val onCover = if (cover.luminance() > 0.52f) Color(0xFF181B22) else Color.White

    Column {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.75f)
                .clip(RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp, topEnd = 12.dp, bottomEnd = 12.dp))
                .background(cover)
                .border(
                    1.dp,
                    Color.Black.copy(alpha = 0.14f),
                    RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp, topEnd = 12.dp, bottomEnd = 12.dp),
                )
                .combinedClickable(onClick = onOpen, onLongClick = { menu = true }),
        ) {
            // Lombada encadernada realista + costura sutil
            Box(Modifier.fillMaxHeight().width(13.dp).background(Color.Black.copy(alpha = 0.18f)))
            Box(Modifier.padding(start = 13.dp).fillMaxHeight().width(1.dp).background(Color.White.copy(alpha = 0.14f)))

            // Etiqueta de papel na capa estilo Goodnotes
            Column(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 22.dp, end = 14.dp, top = 18.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.White.copy(alpha = if (cover.luminance() > 0.52f) 0.45f else 0.13f))
                    .padding(horizontal = 9.dp, vertical = 7.dp),
            ) {
                Text(
                    nb.title,
                    color = onCover,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (nb.pdfFile != null) "Documento PDF" else nb.paper.label,
                    color = onCover.copy(alpha = 0.72f),
                    fontSize = 10.sp,
                    maxLines = 1,
                )
            }

            // Linhas decorativas sutis representando a pauta do caderno
            Canvas(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 24.dp, end = 16.dp, bottom = 16.dp)
                    .fillMaxWidth()
                    .height(26.dp),
            ) {
                val strokeColor = onCover.copy(alpha = 0.18f)
                for (i in 0..2) {
                    val y = size.height * (i / 2f)
                    drawLine(strokeColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                }
            }

            if (nb.favorite) {
                Icon(
                    Icons.Filled.Star,
                    "Favorito",
                    tint = Color(0xFFFFD43B),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp).size(18.dp),
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            Column(Modifier.weight(1f)) {
                Text(nb.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    buildString {
                        append("${nb.pages.size} pág.")
                        if (nb.folder.isNotEmpty()) append(" · ${nb.folder}")
                        else append(" · " + DateFormat.getDateInstance(DateFormat.SHORT).format(Date(nb.updatedAt)))
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Filled.MoreVert, "Opções", modifier = Modifier.size(18.dp))
                }
                DropdownMenu(menu, { menu = false }) {
                    if (inTrash) {
                        DropdownMenuItem(text = { Text("Restaurar") }, onClick = { repo.restore(nb.id); menu = false })
                        DropdownMenuItem(text = { Text("Excluir definitivamente") }, onClick = { repo.deletePermanently(nb.id); menu = false })
                    } else {
                        DropdownMenuItem(text = { Text("Renomear") }, onClick = { menu = false; onRename() })
                        DropdownMenuItem(text = { Text("Mover para pasta…") }, onClick = { menu = false; onMoveFolder() })
                        DropdownMenuItem(
                            text = { Text(if (nb.favorite) "Remover dos favoritos" else "Favoritar") },
                            onClick = { repo.toggleFavorite(nb.id); menu = false },
                        )
                        DropdownMenuItem(text = { Text("Duplicar") }, onClick = { repo.duplicate(nb.id); menu = false })
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            CoverColors.take(7).forEach { c ->
                                Box(Modifier.size(20.dp).clip(CircleShape).background(Color(c)).clickable { repo.setColor(nb.id, c); menu = false })
                            }
                        }
                        DropdownMenuItem(text = { Text("Mover para a lixeira") }, onClick = { repo.trash(nb.id); menu = false })
                    }
                }
            }
        }
    }
}

@Composable
private fun NewNotebookDialog(
    folders: List<String>,
    initialFolder: String,
    defaultTone: Int,
    onDismiss: () -> Unit,
    onCreate: (String, Int, PaperType, PageSize, String, Boolean, Int, Int) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var color by remember { mutableStateOf(CoverColors[0]) }
    var paper by remember { mutableStateOf(PaperType.LINED) }
    var size by remember { mutableStateOf(PageSize.A4) }
    var landscape by remember { mutableStateOf(false) }
    var paperTone by remember { mutableStateOf(defaultTone.coerceIn(0, 3)) }
    var initialPages by remember { mutableStateOf(5) }
    var folder by remember { mutableStateOf(initialFolder) }
    var paperCategory by remember { mutableStateOf("Todas") }

    val categories = remember { listOf("Todas") + PaperType.entries.map { it.category }.distinct() }
    val filteredPapers = remember(paperCategory) {
        if (paperCategory == "Todas") PaperType.entries else PaperType.entries.filter { it.category == paperCategory }
    }

    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier
                .width(680.dp)
                .fillMaxHeight(0.88f),
        ) {
            Column(Modifier.padding(22.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Novo Caderno", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "${size.label} (${if (size == PageSize.SQUARE) "Quadrado" else if (landscape) "Paisagem" else "Retrato"}) · ${paper.label} · $initialPages ${if (initialPages == 1) "página" else "páginas"}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = onDismiss) { Text("Cancelar") }
                    Spacer(Modifier.width(6.dp))
                    androidx.compose.material3.Button(
                        onClick = { onCreate(title, color, paper, size, folder, landscape, initialPages, paperTone) },
                    ) {
                        Text("Criar caderno")
                    }
                }

                HorizontalDivider(Modifier.padding(vertical = 12.dp))

                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    // Coluna esquerda: Prévia ao vivo da Folha + Pauta + Orientação
                    Column(
                        Modifier.width(196.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val (pw, ph) = size.dimensions(landscape)
                        val ratio = (pw / ph).coerceIn(0.65f, 1.65f)
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(190.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                                .padding(14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            MiniSheetPreview(
                                paper = paper,
                                tone = paperTone,
                                aspectRatio = ratio,
                                coverColor = color,
                            )
                        }

                        Text("Tom da folha", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(0 to "Branco", 1 to "Marfim", 2 to "Recicl.", 3 to "Escuro").forEach { (t, name) ->
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { paperTone = t }
                                        .padding(2.dp),
                                ) {
                                    Box(
                                        Modifier
                                            .size(36.dp, 24.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(Color(app.traco.render.PaperPainter.paperColor(t)))
                                            .border(
                                                if (paperTone == t) 2.dp else 1.dp,
                                                if (paperTone == t) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                                RoundedCornerShape(6.dp),
                                            ),
                                    )
                                    Text(name, fontSize = 9.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }

                        Text("Orientação", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = !landscape,
                                onClick = { landscape = false },
                                enabled = size != PageSize.SQUARE,
                                label = { Text("Retrato", fontSize = 11.5.sp) },
                            )
                            FilterChip(
                                selected = landscape,
                                onClick = { landscape = true },
                                enabled = size != PageSize.SQUARE,
                                label = { Text("Paisagem", fontSize = 11.5.sp) },
                            )
                        }
                    }

                    // Coluna direita: Configurações detalhadas
                    Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                title,
                                { title = it },
                                label = { Text("Título do caderno") },
                                singleLine = true,
                                modifier = Modifier.weight(1.2f),
                            )
                            OutlinedTextField(
                                folder,
                                { folder = it },
                                label = { Text("Pasta / Disciplina") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (folders.isNotEmpty()) {
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                folders.forEach { f ->
                                    FilterChip(selected = folder == f, onClick = { folder = f }, label = { Text(f) })
                                }
                            }
                        }

                        Text("Cor da capa", style = MaterialTheme.typography.labelMedium)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CoverColors.forEach { c ->
                                Box(
                                    Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(Color(c))
                                        .border(if (c == color) 2.5.dp else 1.dp, if (c == color) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.15f), CircleShape)
                                        .clickable { color = c },
                                )
                            }
                        }

                        Text("Formato e tamanho da folha", style = MaterialTheme.typography.labelMedium)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            PageSize.entries.forEach { s ->
                                FilterChip(
                                    selected = size == s,
                                    onClick = {
                                        size = s
                                        if (s == PageSize.WIDESCREEN) landscape = true
                                    },
                                    label = { Text("${s.label} · ${s.subtitle}", fontSize = 11.5.sp) },
                                )
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Modelo de folha", style = MaterialTheme.typography.labelMedium)
                            Spacer(Modifier.weight(1f))
                            categories.forEach { cat ->
                                Text(
                                    cat,
                                    fontSize = 11.sp,
                                    fontWeight = if (paperCategory == cat) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (paperCategory == cat) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { paperCategory = cat }
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            filteredPapers.chunked(4).forEach { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    row.forEach { p ->
                                        val sel = paper == p
                                        Box(
                                            Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (sel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                                                .border(
                                                    1.dp,
                                                    if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                                    RoundedCornerShape(10.dp),
                                                )
                                                .clickable { paper = p }
                                                .padding(vertical = 9.dp, horizontal = 6.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                p.label,
                                                fontSize = 11.5.sp,
                                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                                                color = if (sel) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }

                        Text("Páginas iniciais", style = MaterialTheme.typography.labelMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(1, 5, 10, 20, 30).forEach { n ->
                                FilterChip(
                                    selected = initialPages == n,
                                    onClick = { initialPages = n },
                                    label = { Text("$n pág.") },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniSheetPreview(
    paper: PaperType,
    tone: Int,
    aspectRatio: Float,
    coverColor: Int,
) {
    val sheetBg = Color(app.traco.render.PaperPainter.paperColor(tone))
    val darkSheet = tone == 3
    val lineCol = if (darkSheet) Color(0xFF343B4C) else Color(0xFFC9D3E2)
    val marginCol = if (darkSheet) Color(0x88EF4444) else Color(0x66E05252)

    Box(
        Modifier
            .aspectRatio(aspectRatio, matchHeightConstraintsFirst = aspectRatio <= 1f)
            .clip(RoundedCornerShape(8.dp))
            .background(sheetBg)
            .border(1.dp, Color.Black.copy(alpha = 0.18f), RoundedCornerShape(8.dp)),
    ) {
        // Faixa lateral discreta lembrando a capa escolhida
        Box(Modifier.fillMaxHeight().width(5.dp).background(Color(coverColor)))

        Canvas(Modifier.fillMaxSize().padding(start = 7.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)) {
            val w = size.width
            val h = size.height
            when (paper) {
                PaperType.BLANK -> Unit
                PaperType.LINED, PaperType.LINED_NARROW, PaperType.LINED_WIDE, PaperType.LINED_MARGIN -> {
                    val count = when (paper) {
                        PaperType.LINED_NARROW -> 12
                        PaperType.LINED_WIDE -> 6
                        else -> 9
                    }
                    for (i in 1..count) {
                        val y = h * (i.toFloat() / (count + 1))
                        drawLine(lineCol, Offset(0f, y), Offset(w, y), 1.dp.toPx())
                    }
                    if (paper == PaperType.LINED_MARGIN) {
                        drawLine(marginCol, Offset(w * 0.18f, 0f), Offset(w * 0.18f, h), 1.1.dp.toPx())
                    }
                }
                PaperType.TWO_COLUMN -> {
                    val mid = w * 0.5f
                    drawLine(marginCol, Offset(mid, h * 0.14f), Offset(mid, h), 1.dp.toPx())
                    for (i in 2..9) {
                        val y = h * (i / 10f)
                        drawLine(lineCol, Offset(4f, y), Offset(mid - 5f, y), 1.dp.toPx())
                        drawLine(lineCol, Offset(mid + 5f, y), Offset(w - 4f, y), 1.dp.toPx())
                    }
                }
                PaperType.CORNELL -> {
                    val hy = h * 0.16f; val fy = h * 0.80f; val cx = w * 0.30f
                    drawLine(marginCol, Offset(0f, hy), Offset(w, hy), 1.1.dp.toPx())
                    drawLine(marginCol, Offset(0f, fy), Offset(w, fy), 1.1.dp.toPx())
                    drawLine(marginCol, Offset(cx, hy), Offset(cx, fy), 1.1.dp.toPx())
                    for (i in 1..5) {
                        val y = hy + (fy - hy) * (i / 6f)
                        drawLine(lineCol, Offset(cx, y), Offset(w, y), 1.dp.toPx())
                    }
                }
                PaperType.GRID, PaperType.MILLIMETER -> {
                    val step = if (paper == PaperType.MILLIMETER) w / 11f else w / 7f
                    var x = step
                    while (x < w) { drawLine(lineCol, Offset(x, 0f), Offset(x, h), 0.9.dp.toPx()); x += step }
                    var y = step
                    while (y < h) { drawLine(lineCol, Offset(0f, y), Offset(w, y), 0.9.dp.toPx()); y += step }
                }
                PaperType.DOTTED -> {
                    val step = w / 7f
                    var y = step
                    while (y < h) {
                        var x = step
                        while (x < w) { drawCircle(lineCol, 1.4.dp.toPx(), Offset(x, y)); x += step }
                        y += step
                    }
                }
                PaperType.ISOMETRIC -> {
                    val step = h / 7f
                    for (i in 1..6) {
                        val y = i * step
                        drawLine(lineCol, Offset(0f, y), Offset(w, y), 0.8.dp.toPx())
                    }
                    for (i in -3..6) {
                        val x = i * (w / 5f)
                        drawLine(lineCol, Offset(x, 0f), Offset(x + h * 0.57f, h), 0.8.dp.toPx())
                        drawLine(lineCol, Offset(x, h), Offset(x + h * 0.57f, 0f), 0.8.dp.toPx())
                    }
                }
                PaperType.HEXAGONAL -> {
                    val r = w / 7.5f
                    val dy = r * 1.732f
                    for (col in 0..5) {
                        val cx = r + col * r * 1.5f
                        val yOff = if (col % 2 == 1) dy * 0.5f else 0f
                        for (row in 0..5) {
                            val cy = r + row * dy + yOff
                            if (cx < w && cy < h) drawCircle(lineCol, r * 0.72f, Offset(cx, cy), style = androidx.compose.ui.graphics.drawscope.Stroke(0.9.dp.toPx()))
                        }
                    }
                }
                PaperType.PLANNER -> {
                    for (i in 2..8) {
                        val y = h * (i / 9.5f)
                        drawRect(lineCol, Offset(4f, y - 5.dp.toPx()), androidx.compose.ui.geometry.Size(5.dp.toPx(), 5.dp.toPx()), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                        drawLine(lineCol, Offset(14.dp.toPx(), y), Offset(w - 4f, y), 1.dp.toPx())
                    }
                }
                PaperType.MUSIC -> {
                    for (s in 0..2) {
                        val base = h * (0.18f + s * 0.28f)
                        for (k in 0..4) {
                            val y = base + k * 2.6.dp.toPx()
                            drawLine(lineCol, Offset(4f, y), Offset(w - 4f, y), 0.8.dp.toPx())
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderNameDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nova pasta") },
        text = { OutlinedTextField(name, { name = it }, label = { Text("Ex.: Cálculo, Química, Aulas…") }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { onConfirm(name) }) { Text("Criar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun MoveToFolderDialog(currentFolder: String, folders: List<String>, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var custom by remember { mutableStateOf(currentFolder) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Organizar em pasta") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(custom, { custom = it }, label = { Text("Nome da pasta (vazio remove)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (folders.isNotEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = custom.isEmpty(), onClick = { custom = "" }, label = { Text("Sem pasta") })
                        folders.forEach { f -> FilterChip(selected = custom == f, onClick = { custom = f }, label = { Text(f) }) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(custom) }) { Text("Salvar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var title by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Renomear caderno") },
        text = { OutlinedTextField(title, { title = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { onConfirm(title) }) { Text("Salvar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
