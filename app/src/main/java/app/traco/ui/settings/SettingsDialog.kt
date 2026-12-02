package app.traco.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.traco.settings.AppSettings
import app.traco.settings.FingerMode
import app.traco.settings.PenButtonAction
import app.traco.settings.ThemeMode
import app.traco.ui.components.TracoIcons
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun SettingsDialog(s: AppSettings, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp,
            modifier = Modifier.width(580.dp).fillMaxHeight(0.90f),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Configurações", style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Concluir") }
                }

                // -------------------------------------------------------------- Cronômetro de Aulas e Dinâmicas
                ClassroomTimerCard(s)

                Section("Aparência")
                Label("Tema do aplicativo")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { t -> FilterChip(s.theme == t, { s.theme = t }, label = { Text(t.label) }) }
                }
                SwitchRow(
                    "Mostrar sub-barra contextual",
                    "Mantém a barra secundária enxuta fixa abaixo da barra principal.",
                    s.showSubToolbar,
                ) { s.showSubToolbar = it }
                SwitchRow(
                    "Manter tela acesa no caderno",
                    "Impede que o tablet apague a tela durante aulas e resoluções.",
                    s.keepScreenOn,
                ) { s.keepScreenOn = it }

                Section("Caneta e Escrita")
                SwitchRow(
                    "Rabiscar e segurar para virar forma geométrica",
                    "Ao desenhar à mão livre e segurar a ponta parada no fim, converte automaticamente em linha ou forma sem entrar em modo de seleção.",
                    s.shapeHold,
                ) { s.shapeHold = it }
                SliderRow("Tempo parado para virar forma", s.shapeHoldMs.toFloat(), 300f..1100f, "${s.shapeHoldMs} ms") {
                    s.shapeHoldMs = it.roundToInt()
                }
                SwitchRow(
                    "Previsão de movimento da ponta",
                    "Antecipa alguns milissegundos da trajetória da caneta para latência zero.",
                    s.prediction,
                ) { s.prediction = it }
                Label("Botão lateral da caneta")
                PenButtonAction.entries.forEach { a -> RadioRow(a.label, null, s.penButton == a) { s.penButton = a } }

                Section("Toque, Dedo e Palma")
                SwitchRow(
                    "Escrever com 1 dedo",
                    "Desativado (recomendado): 1 dedo rola a página e 2 dedos dão zoom.",
                    s.fingerDrawEnabled,
                ) { s.fingerDrawEnabled = it }
                FingerMode.entries.forEach { m -> RadioRow(m.label, m.hint, s.fingerMode == m) { s.fingerMode = m } }
                SwitchRow(
                    "Rejeição inteligente de palma",
                    "Filtra apoio de punho no toque único sem jamais bloquear a pinça de 2 dedos.",
                    s.palmRejection,
                ) { s.palmRejection = it }
                SliderRow("Diâmetro de palma", s.palmSizeMm, 10f..32f, "${s.palmSizeMm.roundToInt()} mm") { s.palmSizeMm = it }
                SliderRow("Janela após caneta", s.palmWindowMs.toFloat(), 0f..700f, "${s.palmWindowMs} ms") { s.palmWindowMs = it.roundToInt() }
                SwitchRow("Toque rápido com 2 dedos desfaz", "Toque rápido com 3 dedos refaz.", s.twoFingerTapUndo) { s.twoFingerTapUndo = it }

                Section("Avançado")
                SwitchRow(
                    "Painel de diagnóstico técnico",
                    "Exibe taxa de amostragem (Hz), pressão e tempos de quadro na tela.",
                    s.showDiagnostics,
                ) { s.showDiagnostics = it }
            }
        }
    }
}

@Composable
private fun ClassroomTimerCard(s: AppSettings) {
    val timer = s.timer
    LaunchedEffect(timer.running) {
        while (timer.running) {
            timer.tick()
            delay(250)
        }
    }
    val secs = timer.displaySeconds
    val mm = secs / 60
    val ss = secs % 60

    Spacer(Modifier.height(12.dp))
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(TracoIcons.Timer, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Text("Cronômetro para Dinâmicas de Aula", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.weight(1f))
            FilterChip(
                selected = timer.isCountdown,
                onClick = { timer.isCountdown = true; timer.reset() },
                label = { Text("Regressivo") },
            )
            Spacer(Modifier.width(6.dp))
            FilterChip(
                selected = !timer.isCountdown,
                onClick = { timer.isCountdown = false; timer.reset() },
                label = { Text("Progressivo") },
            )
        }

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "%02d:%02d".format(mm, ss),
                fontSize = 36.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                color = if (timer.isFinished) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (timer.isCountdown && !timer.running) {
                    OutlinedButton(onClick = { timer.adjustSeconds(-60) }) { Text("−1m") }
                    OutlinedButton(onClick = { timer.adjustSeconds(60) }) { Text("+1m") }
                }
                Button(onClick = { timer.toggle() }) {
                    Text(if (timer.running) "Pausar" else "Iniciar")
                }
                OutlinedButton(onClick = { timer.reset() }) {
                    Text("Zerar")
                }
            }
        }

        if (timer.isCountdown) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(1, 3, 5, 10, 15, 25, 45).forEach { m ->
                    FilterChip(
                        selected = timer.durationSec == m * 60,
                        onClick = { timer.setPresetMinutes(m) },
                        label = { Text("${m} min") },
                    )
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Mostrar visor discreto na folha quando ativo", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Toque no visor para pausar/retomar e toque longo para zerar.",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = timer.showFloatingBadge, onCheckedChange = { timer.showFloatingBadge = it })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Aviso sonoro ao encerrar contagem", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Switch(checked = timer.beepOnFinish, onCheckedChange = { timer.beepOnFinish = it })
        }
    }
}

@Composable
private fun Section(title: String) {
    HorizontalDivider(Modifier.padding(top = 20.dp, bottom = 10.dp))
    Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun Label(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))

@Composable
private fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun SliderRow(title: String, value: Float, range: ClosedFloatingPointRange<Float>, valueLabel: String, onChange: (Float) -> Unit) {
    Column(Modifier.padding(top = 8.dp)) {
        Row {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.weight(1f))
            Text(valueLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}

@Composable
private fun SwitchRow(title: String, hint: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            hint?.let { Hint(it) }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun RadioRow(title: String, hint: String?, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick)
        Column {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            hint?.let { Hint(it) }
        }
    }
}
