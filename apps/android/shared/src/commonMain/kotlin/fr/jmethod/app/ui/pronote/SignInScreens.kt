package fr.jmethod.app.ui.pronote

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.jmethod.app.pronote.AccountType
import fr.jmethod.app.pronote.City
import fr.jmethod.app.pronote.LoginMethod
import fr.jmethod.app.pronote.PageKind
import fr.jmethod.app.pronote.PronoteUiState
import fr.jmethod.app.pronote.School
import fr.jmethod.app.pronote.SchoolPicker
import fr.jmethod.app.pronote.SchoolPickerState
import fr.jmethod.app.pronote.SchoolStep
import fr.jmethod.app.ui.components.ScrollbarBox
import fr.jmethod.app.ui.platform.LocalPlatform
import fr.jmethod.app.ui.theme.JColors
import fr.jmethod.app.ui.theme.JShapes
import fr.jmethod.app.ui.theme.JSpacing

/*
 * Écrans de connexion (textes : `native/shared/sign-in-help.md`) : « Ton établissement » (ville,
 * Autour de moi sur téléphone, liste), saisie du code, puis l’établissement choisi avec la connexion
 * par l’ENT ou le formulaire natif Pronote.
 */

/** Connexion plein écran, sans barre d’onglets. */
@Composable
fun LoginScreen(viewModel: PronoteViewModel, state: PronoteUiState) {
    val picker by viewModel.picker.uiState.collectAsState()
    LaunchedEffect(picker.step, picker.school) { viewModel.picker.loadInfo() }
    var showHelp by rememberSaveable { mutableStateOf(false) }
    if (showHelp) SignInHelpSheet(onDismiss = { showHelp = false })
    when (picker.step) {
        SchoolStep.SEARCH -> SchoolSearchScreen(viewModel, state, picker, onHelp = { showHelp = true })
        SchoolStep.MANUAL -> FormFrame { ManualSchoolCard(viewModel, state, picker, onHelp = { showHelp = true }) }
        SchoolStep.SCHOOL -> FormFrame { SchoolCard(viewModel, state, picker, onHelp = { showHelp = true }) }
    }
}

/** Colonne centrée et défilante, largeur limitée (fenêtre adaptative existante). */
@Composable
private fun FormFrame(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(JColors.Slate50), contentAlignment = Alignment.TopCenter) {
        val scrollState = rememberScrollState()
        ScrollbarBox(scrollState, Modifier.fillMaxSize()) {
            Column(
                Modifier.align(Alignment.TopCenter).widthIn(max = 560.dp).fillMaxSize().verticalScroll(scrollState)
                    .windowInsetsPadding(WindowInsets.safeDrawing).imePadding().padding(JSpacing.l),
                verticalArrangement = Arrangement.spacedBy(JSpacing.xl),
            ) {
                Spacer(Modifier.height(JSpacing.xl))
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Brand() }
                content()
            }
        }
    }
}

@Composable
private fun HelpLink(onHelp: () -> Unit) {
    TextButton(onClick = onHelp, contentPadding = PaddingValues(horizontal = 0.dp), modifier = Modifier.heightIn(min = 48.dp)) {
        Text("En savoir plus", fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Feedback(text: String?, error: Boolean) {
    if (text == null) return
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (error) JColors.Rose700 else JColors.Slate600,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    )
}

// region Ton établissement

@Composable
private fun SchoolSearchScreen(viewModel: PronoteViewModel, state: PronoteUiState, picker: SchoolPickerState, onHelp: () -> Unit) {
    val search = viewModel.picker
    val controller = viewModel.controller
    val platform = LocalPlatform.current
    val locate = platform.rememberApproximateLocation { position -> search.onPosition(position) }
    val working = state.busy || state.browserStarted
    val listState = rememberLazyListState()
    val schools = picker.visibleSchools
    Box(Modifier.fillMaxSize().background(JColors.Slate50), contentAlignment = Alignment.TopCenter) {
        ScrollbarBox(listState, Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.align(Alignment.TopCenter).widthIn(max = 560.dp).fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing).imePadding(),
                contentPadding = PaddingValues(JSpacing.l),
                verticalArrangement = Arrangement.spacedBy(JSpacing.m),
            ) {
                item(key = "brand") {
                    Column {
                        Spacer(Modifier.height(JSpacing.xl))
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Brand() }
                        Spacer(Modifier.height(JSpacing.l))
                    }
                }
                item(key = "search") {
                    SectionCard(padding = JSpacing.xl) {
                        Text("Connexion", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                        Column {
                            Text("Cherche ta ville pour trouver ton collège ou ton lycée.", style = MaterialTheme.typography.bodyMedium, color = JColors.Slate600)
                            HelpLink(onHelp)
                        }
                        val focus = LocalFocusManager.current
                        OutlinedTextField(
                            value = picker.query,
                            onValueChange = search::onQueryChange,
                            label = { Text("Ville ou code postal") },
                            placeholder = { Text("Exemple : Rennes") },
                            singleLine = true,
                            enabled = !working,
                            trailingIcon = if (picker.searchingCities) {
                                { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = JColors.Violet700) }
                            } else {
                                null
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, autoCorrectEnabled = false, imeAction = ImeAction.Search),
                            // « Rechercher » ferme le clavier : les suggestions de villes restent visibles.
                            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (picker.cities.isNotEmpty()) {
                            Column(Modifier.fillMaxWidth().border(1.dp, JColors.Slate200, JShapes.control)) {
                                picker.cities.forEach { city -> CityRow(city, enabled = !working) {
                                    focus.clearFocus()
                                    search.chooseCity(city)
                                } }
                            }
                        }
                        if (locate != null) {
                            OutlinedButton(
                                onClick = {
                                    search.onLocating()
                                    locate()
                                },
                                enabled = !working && !picker.locating,
                                shape = JShapes.control,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            ) {
                                if (picker.locating) {
                                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = JColors.Violet700)
                                    Spacer(Modifier.size(JSpacing.s))
                                }
                                Text("Autour de moi")
                            }
                        }
                        Feedback(picker.error, error = true)
                    }
                }
                val place = picker.placeLabel
                if (place != null) {
                    item(key = "place") {
                        Column(Modifier.padding(top = JSpacing.m), verticalArrangement = Arrangement.spacedBy(JSpacing.s)) {
                            Text(place, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                            if (picker.searchingSchools) {
                                LinearProgressIndicator(Modifier.fillMaxWidth(), color = JColors.Violet700, trackColor = JColors.Violet100)
                            }
                            if (picker.schools.isNotEmpty()) {
                                OutlinedTextField(
                                    value = picker.filter,
                                    onValueChange = search::onFilterChange,
                                    label = { Text("Filtrer par nom") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            if (picker.noSchool) Feedback("Aucun établissement trouvé autour de cette ville.", error = false)
                        }
                    }
                    items(schools, key = { "school:" + (it.root ?: it.name) + ":" + it.postcode }) { school ->
                        SchoolRow(school, enabled = !working) { search.chooseSchool(school) }
                    }
                }
                item(key = "footer") {
                    Column(Modifier.padding(top = JSpacing.m), verticalArrangement = Arrangement.spacedBy(JSpacing.s)) {
                        TextButton(onClick = search::openManual, enabled = !working, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text("Je connais le code de l’établissement", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(onClick = controller::useLocally, enabled = !working, shape = JShapes.control, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text("Continuer sans Pronote")
                        }
                        Feedback(if (working) state.message else state.formError, error = !working)
                    }
                }
            }
        }
    }
}

@Composable
private fun CityRow(city: City, enabled: Boolean, onClick: () -> Unit) {
    Text(
        city.label,
        style = MaterialTheme.typography.bodyLarge,
        color = JColors.Slate900,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = JSpacing.l, vertical = JSpacing.m),
    )
}

@Composable
private fun SchoolRow(school: School, enabled: Boolean, onClick: () -> Unit) {
    val supported = school.supported
    val description = if (supported) "${school.name}, ${school.detail}" else "${school.name}, ${school.detail}, non pris en charge par Méthodolo J"
    Column(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .background(if (supported) Color.White else JColors.Slate100, JShapes.control)
            .border(BorderStroke(1.dp, JColors.Slate200), JShapes.control)
            .clickable(enabled = enabled && supported, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = description
                if (!supported) disabled()
            }
            .padding(horizontal = JSpacing.l, vertical = JSpacing.m),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(school.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = if (supported) JColors.Slate900 else JColors.Slate500)
        Text(school.detail, style = MaterialTheme.typography.bodyMedium, color = if (supported) JColors.Slate600 else JColors.Slate500)
        if (!supported) Text("Non pris en charge par Méthodolo J", style = MaterialTheme.typography.bodySmall, color = JColors.Slate600)
    }
}

// endregion

// region Saisie du code

@Composable
private fun ManualSchoolCard(viewModel: PronoteViewModel, state: PronoteUiState, picker: SchoolPickerState, onHelp: () -> Unit) {
    val controller = viewModel.controller
    val form = state.form
    val working = state.busy || state.browserStarted
    val submit = { viewModel.picker.submitManual(form.school, form.accountType); Unit }
    SectionCard(padding = JSpacing.xl) {
        Text("Connexion", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        HelpLink(onHelp)
        OutlinedTextField(
            value = form.school,
            onValueChange = controller::onSchoolChange,
            label = { Text("Code ou adresse de l’établissement") },
            placeholder = { Text("abcd1234") },
            singleLine = true,
            enabled = !working,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { if (form.school.isNotBlank()) submit() }),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = submit,
            enabled = !working && form.school.isNotBlank(),
            shape = JShapes.control,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        ) { Text("Continuer", fontWeight = FontWeight.Bold) }
        TextButton(onClick = viewModel.picker::backToSearch, enabled = !working, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("Chercher ma ville")
        }
        OutlinedButton(onClick = controller::useLocally, enabled = !working, shape = JShapes.control, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("Continuer sans Pronote")
        }
        Feedback(picker.error ?: state.formError, error = true)
    }
}

// endregion

// region Établissement choisi

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SchoolCard(viewModel: PronoteViewModel, state: PronoteUiState, picker: SchoolPickerState, onHelp: () -> Unit) {
    val controller = viewModel.controller
    val platform = LocalPlatform.current
    val form = state.form
    val working = state.busy || state.browserStarted
    val info = picker.info
    // ENT actif ou inconnu : parcours principal par l’ENT, si l’appareil peut afficher sa page et si
    // l’adresse est une instance Pronote reconnue (`*.index-education.net`).
    val entRoot = remember(picker.school) { SchoolPicker.rootOf(picker.school) }
    val useEnt = entRoot != null && state.entAvailable && info?.ent != false
    var pronoteForm by rememberSaveable(picker.school) { mutableStateOf(false) }
    val showForm = !useEnt || pronoteForm
    val spaces = AccountType.entries.filter { info == null || (if (it == AccountType.STUDENT) info.student else info.parent) }
    // Deux espaces ouverts et aucun choix : la connexion attend Élève ou Parent.
    val needsAccount = spaces.size > 1 && !form.accountChosen
    val canSubmit = !working && !needsAccount && form.school.isNotBlank() && form.username.isNotBlank() && form.password.isNotEmpty()
    SectionCard(padding = JSpacing.xl) {
        Column(
            // Ordinateur : Entrée envoie le formulaire natif depuis n’importe quel champ.
            Modifier.onKeyEvent { event ->
                val enter = event.key == Key.Enter || event.key == Key.NumPadEnter
                if (platform.isDesktop && showForm && enter && event.type == KeyEventType.KeyUp && canSubmit) {
                    controller.submitCredentials()
                    true
                } else {
                    false
                }
            },
            verticalArrangement = Arrangement.spacedBy(JSpacing.m),
        ) {
            Text(
                picker.schoolName.ifBlank { form.schoolName.ifBlank { form.school } },
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            TextButton(
                onClick = viewModel.picker::changeSchool,
                enabled = !working,
                contentPadding = PaddingValues(horizontal = 0.dp),
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("Changer d’établissement", fontWeight = FontWeight.Bold) }
            if (picker.infoLoading) {
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = JColors.Violet700, trackColor = JColors.Violet100)
            }
            if (spaces.size > 1) {
                Text("Type de compte", style = MaterialTheme.typography.titleSmall)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    spaces.forEachIndexed { index, type ->
                        SegmentedButton(
                            selected = form.accountChosen && form.accountType == type,
                            onClick = { controller.onAccountTypeChange(type) },
                            enabled = !working,
                            shape = SegmentedButtonDefaults.itemShape(index, spaces.size),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text(if (type == AccountType.STUDENT) "Élève" else "Parent") }
                    }
                }
                if (needsAccount) {
                    Text("Choisis Élève ou Parent pour te connecter.", style = MaterialTheme.typography.bodyMedium, color = JColors.Slate600)
                }
            }
            if (useEnt) {
                Button(
                    onClick = controller::signInWithEnt,
                    enabled = !working && !needsAccount && form.school.isNotBlank(),
                    shape = JShapes.control,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) {
                    if (working && state.pageKind == PageKind.ENT) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = JColors.Violet700)
                        Spacer(Modifier.size(JSpacing.m))
                        Text("Connexion…")
                    } else {
                        val again = state.entReconnect && state.savedMethod == LoginMethod.ENT
                        Text(if (again) "Se reconnecter avec l’ENT" else "Se connecter avec l’ENT ou ÉduConnect", fontWeight = FontWeight.Bold)
                    }
                }
                Text(
                    "Utilise les identifiants que tu tapes d’habitude pour ouvrir l’ENT ou ÉduConnect.",
                    style = MaterialTheme.typography.bodyMedium, color = JColors.Slate600,
                )
                if (!pronoteForm) {
                    StayConnected(state, working, ent = true, onChange = controller::onStayConnectedChange)
                    OutlinedButton(
                        onClick = { pronoteForm = true },
                        enabled = !working,
                        shape = JShapes.control,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text("J’ai un identifiant Pronote") }
                }
            }
            if (showForm) {
                NativeLoginForm(viewModel, state, working, canSubmit, onHelp)
            }
            if (working && state.browserStarted && state.pageKind == PageKind.ENT && !state.showBrowser) {
                // Fenêtre de connexion de l’ordinateur, ou reconnexion silencieuse : annulation possible.
                TextButton(onClick = { controller.cancel() }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Annuler") }
            }
            OutlinedButton(onClick = controller::useLocally, enabled = !working, shape = JShapes.control, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("Continuer sans Pronote")
            }
            Feedback(if (working) state.message else state.formError, error = !working)
        }
    }
}

@Composable
private fun StayConnected(state: PronoteUiState, working: Boolean, ent: Boolean, onChange: (Boolean) -> Unit) {
    val platform = LocalPlatform.current
    val form = state.form
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = form.stayConnected, enabled = !working, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Rester connecté", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = form.stayConnected, onCheckedChange = null, enabled = !working)
    }
    if (form.stayConnected) {
        Text(
            if (ent) {
                "Ta connexion à l’ENT est gardée sur cet appareil pour te reconnecter automatiquement."
            } else {
                "Ton identifiant et ton mot de passe sont enregistrés de façon chiffrée, uniquement sur ${platform.device}, pour te reconnecter sans les ressaisir."
            },
            style = MaterialTheme.typography.bodySmall, color = JColors.Slate600,
        )
    }
}

/** Formulaire natif (« J’ai un identifiant Pronote ») : textes et règles inchangés. */
@Composable
private fun NativeLoginForm(viewModel: PronoteViewModel, state: PronoteUiState, working: Boolean, canSubmit: Boolean, onHelp: () -> Unit) {
    val controller = viewModel.controller
    val form = state.form
    Column(verticalArrangement = Arrangement.spacedBy(JSpacing.m)) {
        Column {
            Text(
                "Utilise ton identifiant et ton mot de passe Pronote, pas ceux d’ÉduConnect.",
                style = MaterialTheme.typography.bodyMedium, color = JColors.Slate600,
            )
            HelpLink(onHelp)
        }
        OutlinedTextField(
            value = form.username,
            onValueChange = controller::onUsernameChange,
            label = { Text("Identifiant") },
            singleLine = true,
            enabled = !working,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, autoCorrectEnabled = false, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Username },
        )
        var passwordVisible by rememberSaveable { mutableStateOf(false) }
        OutlinedTextField(
            value = form.password,
            onValueChange = controller::onPasswordChange,
            label = { Text("Mot de passe") },
            singleLine = true,
            enabled = !working,
            visualTransformation = if (passwordVisible && !form.passwordFromStore) VisualTransformation.None else PasswordVisualTransformation(),
            // Un mot de passe enregistré n’est jamais révélable : l’œil n’existe que pour une saisie.
            trailingIcon = if (form.passwordFromStore) null else {
                {
                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                        Icon(
                            if (passwordVisible) EyeOffIcon else EyeIcon,
                            contentDescription = if (passwordVisible) "Masquer le mot de passe" else "Afficher le mot de passe",
                        )
                    }
                }
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (canSubmit) controller.submitCredentials() }),
            modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Password },
        )
        StayConnected(state, working, ent = false, onChange = controller::onStayConnectedChange)
        Button(
            onClick = controller::submitCredentials,
            enabled = canSubmit,
            shape = JShapes.control,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        ) {
            if (working && state.pageKind == PageKind.OFFICIAL) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = JColors.Violet700)
                Spacer(Modifier.size(JSpacing.m))
                Text("Connexion…")
            } else {
                Text("Se connecter", fontWeight = FontWeight.Bold)
            }
        }
    }
}

// endregion
