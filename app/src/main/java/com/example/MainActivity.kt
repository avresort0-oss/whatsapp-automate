package com.example

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.*
import com.example.ui.theme.MyApplicationTheme
import com.example.viewmodel.*
import kotlinx.coroutines.launch
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.Manifest
import android.net.Uri
import java.net.URLEncoder
import android.os.Build
import androidx.core.content.FileProvider
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import com.example.data.CsvImporter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Initialize Local Database & Repository
        val database = AppDatabase.getDatabase(applicationContext)
        val repository = AppRepository(database.appDao())

        setContent {
            MyApplicationTheme {
                val viewModel: AppViewModel = viewModel(
                    factory = AppViewModelFactory(application, repository)
                )

                // Safe drawing context for Edge-to-Edge window insets
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    bottomBar = {
                        val currentTab by viewModel.currentTab.collectAsState()
                        AppBottomNavigation(
                            currentTab = currentTab,
                            onTabSelected = { viewModel.currentTab.value = it }
                        )
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        val currentTab by viewModel.currentTab.collectAsState()
                        when (currentTab) {
                            0 -> CampaignScreen(viewModel = viewModel)
                            1 -> TemplatesScreen(viewModel = viewModel)
                            2 -> GroupsScreen(viewModel = viewModel)
                            3 -> HistoryScreen(viewModel = viewModel)
                            4 -> WaChatsScreen(viewModel = viewModel)
                        }
                    }
                }

                // Handle Campaign events
                LaunchedEffect(key1 = true) {
                    lifecycleScope.launch {
                        repeatOnLifecycle(Lifecycle.State.STARTED) {
                            viewModel.campaignEvents.collect { event ->
                                when (event) {
                                    is CampaignEvent.LaunchWhatsApp -> {
                                        try {
                                            startActivity(event.intent)
                                        } catch (e: Exception) {
                                            Toast.makeText(
                                                this@MainActivity,
                                                "WhatsApp application is not installed!",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                            viewModel.stopCampaign()
                                        }
                                    }
                                    is CampaignEvent.LaunchWhatsAppWithMedia -> {
                                        try {
                                            // Grant read permission to WhatsApp for these URIs
                                            val shareIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                                                type = event.mimeType
                                                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(event.mediaUris))
                                                putExtra(Intent.EXTRA_TEXT, event.message)
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                val pkg = event.packageName
                                                if (pkg != "AUTO") setPackage(pkg)
                                            }
                                            startActivity(Intent.createChooser(shareIntent, "Send via WhatsApp"))
                                        } catch (e: Exception) {
                                            Toast.makeText(
                                                this@MainActivity,
                                                "Failed to share media: ${e.message}",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                    CampaignEvent.CampaignFinished -> {
                                        Toast.makeText(
                                            this@MainActivity,
                                            "Campaign completed successfully!",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                            }
                        }
                    }
                }

                // Handle worker start intent
                val activity = LocalContext.current as ComponentActivity
                LaunchedEffect(activity.intent) {
                    if (activity.intent?.action == "com.example.action.START_CAMPAIGN") {
                        val groupId = activity.intent.getIntExtra("groupId", -1)
                        if (groupId != -1) {
                            val groups = viewModel.contactGroups.value
                            val group = groups.find { it.id == groupId }
                            if (group != null) {
                                viewModel.selectedGroup.value = group
                                // Optionally also set templateText if needed
                                viewModel.startCampaign()
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Refresh accessibility service status
        checkAccessibilityServiceStatus()
    }

    private fun checkAccessibilityServiceStatus() {
        val isEnabled = isAccessibilityServiceEnabled(
            this,
            WhatsAppAutomationService::class.java
        )
        WhatsAppAutomationService.isServiceConnected.value = isEnabled
    }

    private fun isAccessibilityServiceEnabled(
        context: Context,
        service: Class<out android.accessibilityservice.AccessibilityService>
    ): Boolean {
        val expectedComponentName = android.content.ComponentName(context, service)
        val enabledServicesSetting = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val colonSplitter = android.text.TextUtils.SimpleStringSplitter(':')
        colonSplitter.setString(enabledServicesSetting)

        while (colonSplitter.hasNext()) {
            val componentNameString = colonSplitter.next()
            val enabledService = android.content.ComponentName.unflattenFromString(componentNameString)
            if (enabledService != null && enabledService == expectedComponentName) {
                return true
            }
        }
        return false
    }
}

// Bottom Navigation Bar with pills & consistent ripple feedback
@Composable
fun AppBottomNavigation(
    currentTab: Int,
    onTabSelected: (Int) -> Unit
) {
    NavigationBar(
        tonalElevation = 0.dp,
        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f),
        modifier = Modifier
            .padding(16.dp)
            .clip(RoundedCornerShape(32.dp))
            .border(
                BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)),
                RoundedCornerShape(32.dp)
            )
            .testTag("app_bottom_nav")
    ) {
        NavigationBarItem(
            selected = currentTab == 0,
            onClick = { onTabSelected(0) },
            icon = { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Campaigns") },
            label = { Text("Campaigns", fontSize = 10.sp) },
            colors = NavigationBarItemDefaults.colors(
                indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                selectedIconColor = MaterialTheme.colorScheme.primary,
                selectedTextColor = MaterialTheme.colorScheme.primary
            ),
            modifier = Modifier.testTag("nav_campaigns_tab")
        )
        NavigationBarItem(
            selected = currentTab == 1,
            onClick = { onTabSelected(1) },
            icon = { Icon(Icons.Default.Description, contentDescription = "Templates") },
            label = { Text("Templates", fontSize = 10.sp) },
            colors = NavigationBarItemDefaults.colors(
                indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                selectedIconColor = MaterialTheme.colorScheme.primary,
                selectedTextColor = MaterialTheme.colorScheme.primary
            ),
            modifier = Modifier.testTag("nav_templates_tab")
        )
        NavigationBarItem(
            selected = currentTab == 2,
            onClick = { onTabSelected(2) },
            icon = { Icon(Icons.Default.Group, contentDescription = "Groups") },
            label = { Text("Groups", fontSize = 10.sp) },
            colors = NavigationBarItemDefaults.colors(
                indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                selectedIconColor = MaterialTheme.colorScheme.primary,
                selectedTextColor = MaterialTheme.colorScheme.primary
            ),
            modifier = Modifier.testTag("nav_groups_tab")
        )
        NavigationBarItem(
            selected = currentTab == 3,
            onClick = { onTabSelected(3) },
            icon = { Icon(Icons.Default.History, contentDescription = "History") },
            label = { Text("History", fontSize = 10.sp) },
            colors = NavigationBarItemDefaults.colors(
                indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                selectedIconColor = MaterialTheme.colorScheme.primary,
                selectedTextColor = MaterialTheme.colorScheme.primary
            ),
            modifier = Modifier.testTag("nav_history_tab")
        )
        NavigationBarItem(
            selected = currentTab == 4,
            onClick = { onTabSelected(4) },
            icon = { Icon(Icons.Default.Chat, contentDescription = "WA Chats") },
            label = { Text("WA Chats", fontSize = 10.sp) },
            colors = NavigationBarItemDefaults.colors(
                indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                selectedIconColor = MaterialTheme.colorScheme.primary,
                selectedTextColor = MaterialTheme.colorScheme.primary
            ),
            modifier = Modifier.testTag("nav_wa_chats_tab")
        )
    }
}

// 1. CAMPAIGNS SCREEN
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CampaignScreen(viewModel: AppViewModel) {
    val context = LocalContext.current
    val isRunning by viewModel.isCampaignRunning.collectAsState()
    val isPaused by viewModel.isCampaignPaused.collectAsState()
    val progress by viewModel.campaignProgress.collectAsState()
    val total by viewModel.campaignTotal.collectAsState()
    val currentContactName by viewModel.currentContactName.collectAsState()
    val currentContactPhone by viewModel.currentContactPhone.collectAsState()
    val statusText by viewModel.campaignStatusText.collectAsState()
    val successCount by viewModel.campaignSuccessCount.collectAsState()
    val failureCount by viewModel.campaignFailureCount.collectAsState()
    val useRandomDelay by viewModel.useRandomDelay.collectAsState()
    val minDelaySeconds by viewModel.minDelaySeconds.collectAsState()
    val maxDelaySeconds by viewModel.maxDelaySeconds.collectAsState()

    val templates by viewModel.templates.collectAsState()
    val groups by viewModel.contactGroups.collectAsState()

    val selectedTemplate by viewModel.selectedTemplate.collectAsState()
    val selectedGroup by viewModel.selectedGroup.collectAsState()
    val customNumbers by viewModel.customNumbers.collectAsState()
    val defaultCountryCode by viewModel.defaultCountryCode.collectAsState()
    val messageInterval by viewModel.messageInterval.collectAsState()
    val sendMode by viewModel.sendMode.collectAsState()
    val isServiceEnabled by WhatsAppAutomationService.isServiceConnected.collectAsState()
    val whatsAppPackage by viewModel.whatsAppPackage.collectAsState()
    val autoPauseEnabled by viewModel.autoPauseEnabled.collectAsState()
    val autoPauseAfterCount by viewModel.autoPauseAfterCount.collectAsState()
    val autoPauseDurationSeconds by viewModel.autoPauseDurationSeconds.collectAsState()

    // Phase 1B – Gemini AI
    val geminiRephrasingEnabled by viewModel.geminiRephrasingEnabled.collectAsState()
    val geminiTone by viewModel.geminiTone.collectAsState()
    val isGeminiRephrasing by viewModel.isGeminiRephrasing.collectAsState()

    // Phase 2B – Media Attachment
    val selectedMediaUri by viewModel.selectedMediaUri.collectAsState()
    val selectedMediaName by viewModel.selectedMediaName.collectAsState()

    // Phase 2C – Smart Rotation
    val smartRotationEnabled by viewModel.smartRotationEnabled.collectAsState()
    val rotateAfterCount by viewModel.rotateAfterCount.collectAsState()

    // Media picker launcher (images, videos, PDFs)
    val mediaPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            // Take the mimeType and name of the first item for UI display purposes
            val mimeType = context.contentResolver.getType(uris.first()) ?: "*/*"
            val displayName = "${uris.size} files selected"
            viewModel.setMedia(uris, mimeType, displayName)
        }
    }

    // Media permissions launcher
    val mediaPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.any { it }) {
            mediaPickerLauncher.launch("*/*")
        } else {
            Toast.makeText(context, "Storage permission required to attach media", Toast.LENGTH_SHORT).show()
        }
    }

    var showTemplateDropdown by remember { mutableStateOf(false) }
    var showGroupDropdown by remember { mutableStateOf(false) }
    var quickNumber by remember { mutableStateOf("") }
    var quickMessage by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        // Hero Visual Banner
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(110.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.primary,
                            MaterialTheme.colorScheme.tertiary,
                            MaterialTheme.colorScheme.secondary
                        ),
                        start = androidx.compose.ui.geometry.Offset(0f, 0f),
                        end = androidx.compose.ui.geometry.Offset(1000f, 1000f)
                    )
                )
                .padding(16.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Campaign,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(48.dp)
                )
                Spacer(modifier = Modifier.width(16.dp))
                Column {
                    Text(
                        text = "WA Automate Pro",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Text(
                        text = "Automated Bulk WhatsApp campaigns",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.8f)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Active Campaign Panel
        androidx.compose.animation.AnimatedVisibility(
            visible = isRunning,
            enter = androidx.compose.animation.expandVertically() + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.shrinkVertically() + androidx.compose.animation.fadeOut()
        ) {
            ElevatedCard(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp)
                    .testTag("active_campaign_card")
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Active Campaign Status",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (isPaused) MaterialTheme.colorScheme.tertiaryContainer 
                                    else MaterialTheme.colorScheme.primaryContainer
                                )
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = if (isPaused) "PAUSED" else "RUNNING",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = if (isPaused) MaterialTheme.colorScheme.onTertiaryContainer 
                                        else MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                    
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    
                    if (total > 0) {
                        Spacer(modifier = Modifier.height(12.dp))
                        val percentage = (progress * 100 / total).coerceIn(0, 100)
                        
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Campaign Progress",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f))
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = "$percentage%",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    ),
                                    modifier = Modifier.testTag("campaign_percentage_text")
                                )
                            }
                        }
                        
                        Spacer(modifier = Modifier.height(6.dp))
                        
                        LinearProgressIndicator(
                            progress = { progress.toFloat() / total.toFloat() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(10.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .testTag("campaign_progress_bar"),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        )
                        
                        Spacer(modifier = Modifier.height(12.dp))
                        
                        // Success / Failure statistics badges
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(
                                    modifier = Modifier.padding(8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = "$successCount",
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "Successful",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(
                                    modifier = Modifier.padding(8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = "$failureCount",
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                        color = if (failureCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Failed/Timeout",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Current: $currentContactName ($currentContactPhone)",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            Text(
                                text = "$progress of $total processed",
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Button(
                            onClick = { 
                                if (isPaused) {
                                    viewModel.startCampaign() // resumes
                                } else {
                                    viewModel.pauseCampaign()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isPaused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("pause_resume_campaign_button")
                        ) {
                            Icon(
                                imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                contentDescription = if (isPaused) "Resume" else "Pause"
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(if (isPaused) "Resume" else "Pause")
                        }

                        Button(
                            onClick = { viewModel.stopCampaign() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("stop_campaign_button")
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = "Stop")
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Stop")
                        }
                    }
                }
            }
        }

        // Accessibility Service Alert Box
        ElevatedCard(
            colors = CardDefaults.elevatedCardColors(
                containerColor = if (isServiceEnabled) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                } else {
                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f)
                }
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(12.dp)
            ) {
                Icon(
                    imageVector = if (isServiceEnabled) Icons.Default.CheckCircle else Icons.Default.Warning,
                    contentDescription = null,
                    tint = if (isServiceEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(32.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isServiceEnabled) "Accessibility Connected" else "Automation Disconnected",
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = if (isServiceEnabled) "Fully Automatic mode is armed and ready." else "Auto send is offline. Tap enable to automate taps.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (!isServiceEnabled) {
                    Button(
                        onClick = {
                            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            context.startActivity(intent)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("enable_accessibility_button")
                    ) {
                        Text("Enable", fontSize = 12.sp)
                    }
                }
            }
        }

        // Campaign Configuration Setup
        Text("Campaign Setup", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(8.dp))

        // Template Selector Dropdown
        ExposedDropdownMenuBox(
            expanded = showTemplateDropdown,
            onExpandedChange = { if (!isRunning) showTemplateDropdown = !showTemplateDropdown }
        ) {
            OutlinedTextField(
                readOnly = true,
                value = selectedTemplate?.name ?: "No Template Selected",
                onValueChange = {},
                label = { Text("Select Message Template") },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = showTemplateDropdown) },
                colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                modifier = Modifier
                    .fillMaxWidth()
                    .menuAnchor()
                    .testTag("template_selector")
            )
            ExposedDropdownMenu(
                expanded = showTemplateDropdown,
                onDismissRequest = { showTemplateDropdown = false }
            ) {
                templates.forEach { template ->
                    DropdownMenuItem(
                        text = { Text(template.name) },
                        onClick = {
                            viewModel.selectedTemplate.value = template
                            showTemplateDropdown = false
                        }
                    )
                }
                if (templates.isEmpty()) {
                    DropdownMenuItem(
                        text = { Text("+ Create templates in Templates tab", color = MaterialTheme.colorScheme.primary) },
                        onClick = {
                            viewModel.currentTab.value = 1
                            showTemplateDropdown = false
                        }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Target Contact Group Selector Dropdown
        ExposedDropdownMenuBox(
            expanded = showGroupDropdown,
            onExpandedChange = { if (!isRunning) showGroupDropdown = !showGroupDropdown }
        ) {
            OutlinedTextField(
                readOnly = true,
                value = selectedGroup?.name ?: "None (Use Manual Numbers Only)",
                onValueChange = {},
                label = { Text("Select Contact Group") },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = showGroupDropdown) },
                colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                modifier = Modifier
                    .fillMaxWidth()
                    .menuAnchor()
                    .testTag("group_selector")
            )
            ExposedDropdownMenu(
                expanded = showGroupDropdown,
                onDismissRequest = { showGroupDropdown = false }
            ) {
                DropdownMenuItem(
                    text = { Text("None (Use Manual Numbers)") },
                    onClick = {
                        viewModel.selectedGroup.value = null
                        showGroupDropdown = false
                    }
                )
                groups.forEach { group ->
                    DropdownMenuItem(
                        text = { Text(group.name) },
                        onClick = {
                            viewModel.selectedGroup.value = group
                            showGroupDropdown = false
                        }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Manual Text Area Numbers Input
        OutlinedTextField(
            value = customNumbers,
            onValueChange = { if (!isRunning) viewModel.customNumbers.value = it },
            label = { Text("Manual Contacts (Comma-Separated/Lines)") },
            placeholder = { Text("e.g. 5550199, John\n5550188, Jane") },
            minLines = 3,
            maxLines = 5,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("manual_numbers_input")
        )
        Text(
            text = "Specify 'Phone, Name' or just 'Phone' on separate lines.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
        )

        // Settings Card (Default Country Code, Delay Settings, Send Mode)
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Automation Settings", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = defaultCountryCode,
                    onValueChange = { if (!isRunning) viewModel.defaultCountryCode.value = it },
                    label = { Text("Default Country Code") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("country_code_input")
                )

                Spacer(modifier = Modifier.height(12.dp))

                // Toggle for Random Delay
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Anti-Ban Random Delay",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                        )
                        Text(
                            text = "Varies timing to simulate human sending patterns",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = useRandomDelay,
                        onCheckedChange = { if (!isRunning) viewModel.useRandomDelay.value = it },
                        modifier = Modifier.testTag("random_delay_switch")
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (useRandomDelay) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = minDelaySeconds.toString(),
                            onValueChange = {
                                if (!isRunning) {
                                    val intVal = it.toIntOrNull() ?: 3
                                    viewModel.minDelaySeconds.value = intVal
                                }
                            },
                            label = { Text("Min Delay (Secs)") },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("min_delay_input")
                        )

                        OutlinedTextField(
                            value = maxDelaySeconds.toString(),
                            onValueChange = {
                                if (!isRunning) {
                                    val intVal = it.toIntOrNull() ?: 8
                                    viewModel.maxDelaySeconds.value = intVal
                                }
                            },
                            label = { Text("Max Delay (Secs)") },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("max_delay_input")
                        )
                    }
                } else {
                    OutlinedTextField(
                        value = messageInterval.toString(),
                        onValueChange = {
                            if (!isRunning) {
                                val intVal = it.toIntOrNull() ?: 4
                                viewModel.messageInterval.value = intVal
                            }
                        },
                        label = { Text("Fixed Delay (Secs)") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("delay_input")
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Toggle sending mode
                Text("Campaign Running Mode:", style = MaterialTheme.typography.bodySmall)
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val modeButtonColorActive = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                    val modeButtonColorInactive = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)

                    Button(
                        onClick = { if (!isRunning) viewModel.sendMode.value = "SEMI" },
                        colors = if (sendMode == "SEMI") modeButtonColorActive else modeButtonColorInactive,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("mode_semi_button")
                    ) {
                        Text(
                            "Semi-Auto",
                            color = if (sendMode == "SEMI") MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Button(
                        onClick = { if (!isRunning) viewModel.sendMode.value = "AUTO" },
                        colors = if (sendMode == "AUTO") modeButtonColorActive else modeButtonColorInactive,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("mode_auto_button")
                    ) {
                        Text(
                            "Fully Auto",
                            color = if (sendMode == "AUTO") MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Target WhatsApp App Selector
                Text("Target WhatsApp App:", style = MaterialTheme.typography.bodySmall)
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val pkgActive = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                    val pkgInactive = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)

                    Button(
                        onClick = { if (!isRunning) viewModel.whatsAppPackage.value = "AUTO" },
                        colors = if (whatsAppPackage == "AUTO") pkgActive else pkgInactive,
                        modifier = Modifier.weight(1f).testTag("pkg_auto_button"),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Text(
                            "Auto Detect",
                            fontSize = 11.sp,
                            color = if (whatsAppPackage == "AUTO") MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Button(
                        onClick = { if (!isRunning) viewModel.whatsAppPackage.value = "com.whatsapp" },
                        colors = if (whatsAppPackage == "com.whatsapp") pkgActive else pkgInactive,
                        modifier = Modifier.weight(1f).testTag("pkg_whatsapp_button"),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Text(
                            "WhatsApp",
                            fontSize = 11.sp,
                            color = if (whatsAppPackage == "com.whatsapp") MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Button(
                        onClick = { if (!isRunning) viewModel.whatsAppPackage.value = "com.whatsapp.w4b" },
                        colors = if (whatsAppPackage == "com.whatsapp.w4b") pkgActive else pkgInactive,
                        modifier = Modifier.weight(1f).testTag("pkg_w4b_button"),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Text(
                            "WA Business",
                            fontSize = 11.sp,
                            color = if (whatsAppPackage == "com.whatsapp.w4b") MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
                Spacer(modifier = Modifier.height(12.dp))

                // Toggle for Anti-ban Auto-Pause Warm-up limit
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Campaign Auto-Pause",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                        )
                        Text(
                            text = "Safely pauses campaign to mimic natural human patterns",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = autoPauseEnabled,
                        onCheckedChange = { if (!isRunning) viewModel.autoPauseEnabled.value = it },
                        modifier = Modifier.testTag("auto_pause_switch")
                    )
                }

                if (autoPauseEnabled) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = autoPauseAfterCount.toString(),
                            onValueChange = {
                                if (!isRunning) {
                                    val intVal = it.toIntOrNull() ?: 10
                                    viewModel.autoPauseAfterCount.value = intVal
                                }
                            },
                            label = { Text("Pause After (Msgs)") },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("auto_pause_count_input")
                        )

                        OutlinedTextField(
                            value = autoPauseDurationSeconds.toString(),
                            onValueChange = {
                                if (!isRunning) {
                                    val intVal = it.toIntOrNull() ?: 30
                                    viewModel.autoPauseDurationSeconds.value = intVal
                                }
                            },
                            label = { Text("Pause Delay (Secs)") },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("auto_pause_duration_input")
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // ── Phase 1B: Gemini AI Personalization Card ──────────────────────────
        ElevatedCard(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.elevatedCardColors(
                containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f)
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.15f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                "Gemini AI Rephrasing",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "Uniquely rewrites each message to avoid spam detection",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Switch(
                        checked = geminiRephrasingEnabled,
                        onCheckedChange = { if (!isRunning) viewModel.geminiRephrasingEnabled.value = it },
                        modifier = Modifier.testTag("gemini_rephrasing_switch")
                    )
                }

                if (geminiRephrasingEnabled) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Tone:", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(6.dp))
                    val tones = listOf("Professional", "Warm", "Urgent", "Casual")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        tones.forEach { tone ->
                            val isActive = geminiTone == tone
                            FilterChip(
                                selected = isActive,
                                onClick = { if (!isRunning) viewModel.geminiTone.value = tone },
                                label = { Text(tone, fontSize = 11.sp) },
                                modifier = Modifier.weight(1f).testTag("tone_${tone.lowercase()}")
                            )
                        }
                    }
                    if (isGeminiRephrasing) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            Text("AI rephrasing...", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
                    Spacer(modifier = Modifier.height(8.dp))

                    val autoTranslateEnabled by viewModel.autoTranslateEnabled.collectAsState()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Auto-Translate to Native Language",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "Uses the contact's country code to translate the message.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = autoTranslateEnabled,
                            onCheckedChange = { if (!isRunning) viewModel.autoTranslateEnabled.value = it },
                            modifier = Modifier.testTag("auto_translate_switch")
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // ── Phase 2B: Media Attachment Card ───────────────────────────────────
        ElevatedCard(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.elevatedCardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.3f)
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.AttachFile,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                "Media Attachment",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                if (selectedMediaUri != null) selectedMediaName ?: "File selected"
                                else "Attach image, video or document (optional)",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (selectedMediaUri != null) MaterialTheme.colorScheme.secondary
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (selectedMediaUri != null) {
                            IconButton(
                                onClick = { viewModel.clearMedia() },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Remove media",
                                    tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                if (!isRunning) {
                                    val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
                                    } else {
                                        arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                                    }
                                    val allGranted = perms.all {
                                        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
                                    }
                                    if (allGranted) mediaPickerLauncher.launch("*/*")
                                    else mediaPermissionLauncher.launch(perms)
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.testTag("attach_media_button")
                        ) {
                            Text(if (selectedMediaUri != null) "Change" else "Browse", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // ── Phase 2C: Smart Rotation Card ────────────────────────────────────
        if (whatsAppPackage == "AUTO") {
            ElevatedCard(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Smart Account Rotation",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "Alternates between WhatsApp & WA Business every N messages",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = smartRotationEnabled,
                            onCheckedChange = { if (!isRunning) viewModel.smartRotationEnabled.value = it },
                            modifier = Modifier.testTag("smart_rotation_switch")
                        )
                    }
                    if (smartRotationEnabled) {
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = rotateAfterCount.toString(),
                            onValueChange = { viewModel.rotateAfterCount.value = it.toIntOrNull() ?: 50 },
                            label = { Text("Rotate every N messages") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("rotate_count_input")
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        // Pro Guide Info Box for Personalization
        ElevatedCard(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.elevatedCardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.2f)
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "💡 Pro Bulk Personalization Guide",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Avoid getting banned by WhatsApp by varying message text and using safe tags:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                
                Text(
                    text = "1. Spintax Randomization: Use {{Hi|Hello|Hey}} in templates. It randomly chooses an option for each contact to make every message unique.",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "2. Dynamic Custom Variables: Input contacts as 'Phone, Name, Var1, Var2, Var3' and reference them using {var1}, {var2}, {var3} in templates.",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "3. Standard Tags: Use {name} or {phone} for direct field replacements.",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        // Campaign Launcher Buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(
                onClick = {
                    if (isRunning) {
                        viewModel.stopCampaign()
                    } else {
                        if (sendMode == "AUTO" && !isServiceEnabled) {
                            Toast.makeText(context, "Please enable Accessibility service first!", Toast.LENGTH_LONG).show()
                        } else {
                            viewModel.startCampaign()
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isRunning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 8.dp, pressedElevation = 4.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp)
                    .testTag("launch_campaign_button")
            ) {
                Icon(
                    imageVector = if (isRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
                    contentDescription = if (isRunning) "Stop" else "Start"
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isRunning) "Stop" else "Start",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Black
                )
            }

            if (!isRunning) {
                val workManager = androidx.work.WorkManager.getInstance(context)
                Button(
                    onClick = {
                        val group = selectedGroup
                        if (group == null) {
                            Toast.makeText(context, "Please select a group first!", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        
                        val data = androidx.work.workDataOf(
                            "groupId" to group.id,
                            "templateText" to (selectedTemplate?.content ?: "")
                        )
                        
                        val workRequest = androidx.work.OneTimeWorkRequestBuilder<com.example.service.CampaignWorker>()
                            // E.g. Schedule 1 minute in the future for testing
                            .setInitialDelay(1, java.util.concurrent.TimeUnit.MINUTES)
                            .setInputData(data)
                            .build()
                            
                        workManager.enqueue(workRequest)
                        Toast.makeText(context, "Campaign Scheduled for 1 min!", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.tertiary,
                        contentColor = MaterialTheme.colorScheme.onTertiary
                    ),
                    elevation = ButtonDefaults.buttonElevation(defaultElevation = 8.dp, pressedElevation = 4.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Schedule,
                        contentDescription = "Schedule"
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Schedule",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
        Spacer(modifier = Modifier.height(16.dp))

        // Direct Chat / Quick Message Card
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.25f)
            ),
            modifier = Modifier.fillMaxWidth().testTag("direct_chat_card")
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Chat,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        "Direct Chat Utility",
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "Instantly start a WhatsApp chat with any unsaved number.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = quickNumber,
                    onValueChange = { quickNumber = it },
                    label = { Text("Phone Number") },
                    placeholder = { Text("e.g. +15551234567") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("direct_chat_phone_input")
                )
                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = quickMessage,
                    onValueChange = { quickMessage = it },
                    label = { Text("Message Text (Optional)") },
                    placeholder = { Text("Hello, let's connect!") },
                    minLines = 2,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth().testTag("direct_chat_msg_input")
                )
                Spacer(modifier = Modifier.height(12.dp))

                Button(
                    onClick = {
                        if (quickNumber.isBlank()) {
                            Toast.makeText(context, "Please enter a phone number!", Toast.LENGTH_SHORT).show()
                        } else {
                            var phone = quickNumber.trim()
                            if (!phone.startsWith("+") && !phone.startsWith("00")) {
                                val countryCode = defaultCountryCode.trim().removePrefix("+")
                                val cleanedPhone = if (phone.startsWith("0")) phone.substring(1) else phone
                                phone = "+$countryCode$cleanedPhone"
                            }
                            
                            val encodedMsg = URLEncoder.encode(quickMessage, "UTF-8")
                            val uriString = "https://api.whatsapp.com/send?phone=$phone&text=$encodedMsg"
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriString)).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                if (whatsAppPackage != "AUTO") {
                                    setPackage(whatsAppPackage)
                                }
                            }
                            try {
                                context.startActivity(intent)
                                Toast.makeText(context, "Launching chat...", Toast.LENGTH_SHORT).show()
                            } catch (e: Exception) {
                                Toast.makeText(context, "WhatsApp app not installed or error!", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("direct_chat_launch_button"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.secondary
                    )
                ) {
                    Icon(imageVector = Icons.Default.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Launch Direct Chat")
                }
            }
        }
    }
}

// 2. TEMPLATES SCREEN
@Composable
fun TemplatesScreen(viewModel: AppViewModel) {
    val templates by viewModel.templates.collectAsState()
    var showAddDialog by remember { mutableStateOf(false) }
    var templateName by remember { mutableStateOf("") }
    var templateContent by remember { mutableStateOf("") }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
        ) {
            Text(
                text = "Message Templates",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Define personalized message models for fast sending.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(16.dp))

            if (templates.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Description,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            "No Templates Saved",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Create message structures. Utilize {name} or {phone} variables inside the text content to inject custom client metadata dynamically.",
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(templates, key = { it.id }) { template ->
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("template_item_${template.id}")
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = template.name,
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    IconButton(
                                        onClick = { viewModel.deleteTemplate(template) },
                                        modifier = Modifier.testTag("delete_template_${template.id}")
                                    ) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = "Delete Template",
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = template.content,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        // Floating Action Button to add template
        FloatingActionButton(
            onClick = {
                templateName = ""
                templateContent = ""
                showAddDialog = true
            },
            containerColor = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(24.dp)
                .testTag("add_template_fab")
        ) {
            Icon(Icons.Default.Add, contentDescription = "Create Template")
        }

        // Elegant dialog to add template
        if (showAddDialog) {
            AlertDialog(
                onDismissRequest = { showAddDialog = false },
                title = { Text("Create Template") },
                text = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = templateName,
                            onValueChange = { templateName = it },
                            label = { Text("Template Name") },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("template_name_input")
                        )
                        OutlinedTextField(
                            value = templateContent,
                            onValueChange = { templateContent = it },
                            label = { Text("Message Template Body") },
                            placeholder = { Text("Hello {name}, your code is {phone}...") },
                            minLines = 4,
                            maxLines = 6,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("template_body_input")
                        )
                        Text(
                            text = "Variables: {name}, {phone}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            if (templateName.isNotEmpty() && templateContent.isNotEmpty()) {
                                viewModel.saveTemplate(templateName, templateContent)
                                showAddDialog = false
                            }
                        },
                        modifier = Modifier.testTag("save_template_button")
                    ) {
                        Text("Save")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showAddDialog = false }) {
                        Text("Cancel")
                    }
                }
            )
        }
    }
}

// 3. GROUPS SCREEN
@Composable
fun GroupsScreen(viewModel: AppViewModel) {
    val groups by viewModel.contactGroups.collectAsState()
    var showAddGroupDialog by remember { mutableStateOf(false) }
    var groupName by remember { mutableStateOf("") }
    var groupContacts by remember { mutableStateOf("") }

    val context = LocalContext.current
    var showDeviceContactsPicker by remember { mutableStateOf(false) }
    var contactsListState by remember { mutableStateOf<List<DeviceContact>>(emptyList()) }
    var contactQueryState by remember { mutableStateOf("") }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            contactsListState = fetchDeviceContacts(context)
            showDeviceContactsPicker = true
        } else {
            Toast.makeText(context, "Contacts permission is required to import contacts!", Toast.LENGTH_LONG).show()
        }
    }

    // CSV / file import launcher
    var csvImportError by remember { mutableStateOf<String?>(null) }
    val csvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                val stream = context.contentResolver.openInputStream(uri)
                if (stream != null) {
                    val parsed = CsvImporter.parse(stream)
                    stream.close()
                    if (parsed.isEmpty()) {
                        csvImportError = "No valid contacts found in file."
                    } else {
                        // Pre-fill textarea for review before saving
                        groupContacts = parsed.joinToString("\n") { "${it.phone}, ${it.name}" }
                        Toast.makeText(context, "${parsed.size} contacts imported from CSV", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                csvImportError = "Failed to read file: ${e.message}"
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
        ) {
            Text(
                text = "Contact Groups",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Assemble group mailing lists for target audiences.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(16.dp))

            if (groups.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Group,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            "No Groups Created",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Create contact groups. Paste client database dumps directly inside the creator input fields.",
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(groups, key = { it.id }) { group ->
                        var expanded by remember { mutableStateOf(false) }
                        val contacts by viewModel.getContactsForGroup(group.id).collectAsState(initial = emptyList())

                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { expanded = !expanded }
                                .testTag("group_item_${group.id}")
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column {
                                        Text(
                                            text = group.name,
                                            fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                        Text(
                                            text = "${contacts.size} Contacts",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Row {
                                        IconButton(
                                            onClick = { viewModel.deleteGroup(group) },
                                            modifier = Modifier.testTag("delete_group_${group.id}")
                                        ) {
                                            Icon(
                                                Icons.Default.Delete,
                                                contentDescription = "Delete Group",
                                                tint = MaterialTheme.colorScheme.error
                                            )
                                        }
                                        Icon(
                                            imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                            contentDescription = null,
                                            modifier = Modifier.align(Alignment.CenterVertically)
                                        )
                                    }
                                }

                                AnimatedVisibility(visible = expanded) {
                                    Column {
                                        Spacer(modifier = Modifier.height(8.dp))
                                        HorizontalDivider()
                                        Spacer(modifier = Modifier.height(8.dp))
                                        if (contacts.isEmpty()) {
                                            Text("No contacts in this group.", style = MaterialTheme.typography.bodySmall)
                                        } else {
                                            contacts.forEach { contact ->
                                                Row(
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(vertical = 4.dp)
                                                ) {
                                                    Column {
                                                        Text(contact.name, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
                                                        Text(contact.phone, style = MaterialTheme.typography.bodySmall)
                                                    }
                                                    IconButton(
                                                        onClick = { viewModel.deleteContact(contact) },
                                                        modifier = Modifier.size(36.dp)
                                                    ) {
                                                        Icon(
                                                            Icons.Default.Delete,
                                                            contentDescription = "Delete Contact",
                                                            tint = MaterialTheme.colorScheme.error.copy(alpha = 0.7f),
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Floating Action Button to add Group
        FloatingActionButton(
            onClick = {
                groupName = ""
                groupContacts = ""
                showAddGroupDialog = true
            },
            containerColor = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(24.dp)
                .testTag("add_group_fab")
        ) {
            Icon(Icons.Default.Add, contentDescription = "Create Group")
        }

        // Dialog to create Group
        if (showAddGroupDialog) {
            AlertDialog(
                onDismissRequest = { showAddGroupDialog = false },
                title = { Text("Create Mailing List Group") },
                text = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = groupName,
                            onValueChange = { groupName = it },
                            label = { Text("Group Name") },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("group_name_input")
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Contacts (Phone, Name CSV)",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            // Inline buttons row
                            Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                                TextButton(
                                    onClick = { csvLauncher.launch("text/*") },
                                    modifier = Modifier.testTag("import_csv_button")
                                ) {
                                    Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text("CSV", fontSize = 11.sp)
                                }
                                TextButton(
                                    onClick = {
                                        val hasPermission = ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.READ_CONTACTS
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (hasPermission) {
                                            contactsListState = fetchDeviceContacts(context)
                                            showDeviceContactsPicker = true
                                        } else {
                                            permissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                                        }
                                    },
                                    modifier = Modifier.testTag("import_contacts_button")
                                ) {
                                    Icon(Icons.Default.Contacts, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text("Device", fontSize = 11.sp)
                                }
                            }
                        }
                        if (csvImportError != null) {
                            Text(csvImportError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        OutlinedTextField(
                            value = groupContacts,
                            onValueChange = { groupContacts = it },
                            placeholder = { Text("e.g. +15550199, John Doe\n+15550188, Jane") },
                            minLines = 4,
                            maxLines = 6,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("group_contacts_input")
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            if (groupName.isNotEmpty() && groupContacts.isNotEmpty()) {
                                viewModel.saveGroupWithContacts(groupName, groupContacts)
                                showAddGroupDialog = false
                            }
                        },
                        modifier = Modifier.testTag("save_group_button")
                    ) {
                        Text("Import")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showAddGroupDialog = false }) {
                        Text("Cancel")
                    }
                }
            )
        }

        if (showDeviceContactsPicker) {
            AlertDialog(
                onDismissRequest = { showDeviceContactsPicker = false },
                title = { Text("Select Device Contacts") },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxHeight(0.7f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = contactQueryState,
                            onValueChange = { contactQueryState = it },
                            label = { Text("Search Contacts") },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("contacts_search_input")
                        )

                        val filteredContacts = contactsListState.filter {
                            it.name.contains(contactQueryState, ignoreCase = true) ||
                            it.phone.contains(contactQueryState, ignoreCase = true)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${filteredContacts.count { it.isSelected }} Selected",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold
                            )
                            Row {
                                TextButton(onClick = {
                                    contactsListState = contactsListState.map { it.copy(isSelected = true) }
                                }) {
                                    Text("Select All", fontSize = 11.sp)
                                }
                                TextButton(onClick = {
                                    contactsListState = contactsListState.map { it.copy(isSelected = false) }
                                }) {
                                    Text("Clear All", fontSize = 11.sp)
                                }
                            }
                        }

                        if (filteredContacts.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("No contacts found", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                items(filteredContacts) { contact ->
                                    val isSelected = contact.isSelected
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                contactsListState = contactsListState.map {
                                                    if (it.phone == contact.phone) it.copy(isSelected = !isSelected) else it
                                                }
                                            }
                                            .padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Checkbox(
                                            checked = isSelected,
                                            onCheckedChange = { checked ->
                                                contactsListState = contactsListState.map {
                                                    if (it.phone == contact.phone) it.copy(isSelected = checked) else it
                                                }
                                            }
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Column {
                                            Text(contact.name, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
                                            Text(contact.phone, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val selectedContacts = contactsListState.filter { it.isSelected }
                            if (selectedContacts.isNotEmpty()) {
                                val csvLines = selectedContacts.joinToString("\n") { "${it.phone}, ${it.name}" }
                                groupContacts = if (groupContacts.trim().isEmpty()) {
                                    csvLines
                                } else {
                                    groupContacts.trim() + "\n" + csvLines
                                }
                            }
                            showDeviceContactsPicker = false
                        },
                        modifier = Modifier.testTag("confirm_import_contacts")
                    ) {
                        Text("Add Selected")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showDeviceContactsPicker = false }) {
                        Text("Cancel")
                    }
                }
            )
        }
    }
}

// 4. CAMPAIGN HISTORY SCREEN
@Composable
fun HistoryScreen(viewModel: AppViewModel) {
    val logs by viewModel.historyLogs.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                Text(
                    text = "Transmission History",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Track transmission statistics & dispatch success rates.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (logs.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val context = LocalContext.current
                    IconButton(
                        onClick = {
                            val csvHeader = "ID,Timestamp,ContactName,Phone,Message,Status\n"
                            val csvRows = logs.joinToString("\n") { log ->
                                "${log.id},\"${log.timestamp}\",\"${log.contactName.replace("\"", "\"\"")}\",\"${log.phone}\",\"${log.message.replace("\"", "\"\"")}\",\"${log.status}\""
                            }
                            val csvText = csvHeader + csvRows
                            
                            val sendIntent = Intent().apply {
                                action = Intent.ACTION_SEND
                                type = "text/csv"
                                putExtra(Intent.EXTRA_SUBJECT, "WhatsApp Campaign History Log")
                                putExtra(Intent.EXTRA_TEXT, csvText)
                            }
                            val shareIntent = Intent.createChooser(sendIntent, "Export Campaign Report")
                            context.startActivity(shareIntent)
                        },
                        modifier = Modifier.testTag("export_history_button")
                    ) {
                        Icon(
                            Icons.Default.Share,
                            contentDescription = "Export to CSV",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    IconButton(
                        onClick = { viewModel.clearLogs() },
                        modifier = Modifier.testTag("clear_history_button")
                    ) {
                        Icon(
                            Icons.Default.DeleteSweep,
                            contentDescription = "Clear History",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // ── Analytics Section ─────────────────────────────────────────────────
        val totalSent = logs.size
        val successful = logs.count { it.status.startsWith("SENT") }
        val failures = totalSent - successful
        val successRate = if (totalSent > 0) successful * 100 / totalSent else 0

        val dailyStats by viewModel.dailyStats.collectAsState()
        LaunchedEffect(logs.size) { viewModel.loadDailyStats() }

        // KPI Cards row
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                modifier = Modifier.weight(1f)
            ) {
                Column(modifier = Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Total", style = MaterialTheme.typography.labelSmall)
                    Text("$totalSent", fontSize = 22.sp, fontWeight = FontWeight.Black)
                }
            }
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                modifier = Modifier.weight(1f)
            ) {
                Column(modifier = Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Sent", style = MaterialTheme.typography.labelSmall)
                    Text("$successful", fontSize = 22.sp, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.secondary)
                }
            }
            Card(
                colors = CardDefaults.cardColors(containerColor = if (failures > 0) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.weight(1f)
            ) {
                Column(modifier = Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Failed", style = MaterialTheme.typography.labelSmall)
                    Text("$failures", fontSize = 22.sp, fontWeight = FontWeight.Black,
                        color = if (failures > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                modifier = Modifier.weight(1f)
            ) {
                Column(modifier = Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Rate", style = MaterialTheme.typography.labelSmall)
                    Text("$successRate%", fontSize = 22.sp, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.tertiary)
                }
            }
        }

        if (logs.isNotEmpty()) {
            Spacer(modifier = Modifier.height(12.dp))

            // ── Donut + Bar charts side-by-side ───────────────────────────────
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Donut chart — Sent vs Failed
                Card(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceColorAtElevation(2.dp)
                    )
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val sentColor = MaterialTheme.colorScheme.primary
                        val failColor = MaterialTheme.colorScheme.error
                        val trackColor = MaterialTheme.colorScheme.surfaceVariant
                        Canvas(modifier = Modifier.size(100.dp)) {
                            val stroke = 18f
                            val sweep = if (totalSent > 0) successful.toFloat() / totalSent * 360f else 0f
                            // Track
                            drawArc(color = trackColor, startAngle = -90f, sweepAngle = 360f, useCenter = false,
                                style = Stroke(width = stroke, cap = StrokeCap.Round))
                            // Sent arc
                            if (sweep > 0f) drawArc(color = sentColor, startAngle = -90f, sweepAngle = sweep, useCenter = false,
                                style = Stroke(width = stroke, cap = StrokeCap.Round))
                            // Failed arc
                            if (sweep < 360f && totalSent > 0) drawArc(color = failColor, startAngle = -90f + sweep, sweepAngle = 360f - sweep, useCenter = false,
                                style = Stroke(width = stroke, cap = StrokeCap.Round))
                            // Center text
                            drawContext.canvas.nativeCanvas.drawText(
                                "$successRate%",
                                size.width / 2f,
                                size.height / 2f + 14f,
                                android.graphics.Paint().apply {
                                    color = sentColor.toArgb()
                                    textSize = 30f
                                    textAlign = android.graphics.Paint.Align.CENTER
                                    isFakeBoldText = true
                                }
                            )
                        }
                        Column(
                            modifier = Modifier.align(Alignment.BottomCenter),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("Delivery Rate", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                // Bar chart — 7-day delivery trend
                Card(
                    modifier = Modifier.weight(2f).fillMaxHeight(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceColorAtElevation(2.dp)
                    )
                ) {
                    Column(modifier = Modifier.fillMaxSize().padding(10.dp)) {
                        Text("7-Day Trend",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        if (dailyStats.isEmpty()) {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("No data yet", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
                            }
                        } else {
                            val barColor = MaterialTheme.colorScheme.primary
                            val failBarColor = MaterialTheme.colorScheme.error.copy(alpha = 0.7f)
                            val maxCount = dailyStats.maxOfOrNull { it.sentCount + it.failedCount } ?: 1
                            val sdf = SimpleDateFormat("EEE", Locale.getDefault())
                            Row(
                                modifier = Modifier.fillMaxSize(),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.Bottom
                            ) {
                                dailyStats.forEach { stat ->
                                    val total = stat.sentCount + stat.failedCount
                                    val sentFrac = if (total > 0) stat.sentCount.toFloat() / maxCount else 0f
                                    val failFrac = if (total > 0) stat.failedCount.toFloat() / maxCount else 0f
                                    val dayLabel = sdf.format(Date(stat.dayEpoch))
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Canvas(modifier = Modifier.weight(1f).fillMaxWidth(0.6f)) {
                                            val barW = size.width * 0.7f
                                            val x = (size.width - barW) / 2f
                                            val failH = size.height * failFrac
                                            val sentH = size.height * sentFrac
                                            if (failH > 0f) drawRect(color = failBarColor, topLeft = Offset(x, 0f), size = Size(barW, failH))
                                            if (sentH > 0f) drawRect(color = barColor, topLeft = Offset(x, failH), size = Size(barW, sentH))
                                        }
                                        Spacer(modifier = Modifier.height(3.dp))
                                        Text(dayLabel, style = MaterialTheme.typography.labelSmall, fontSize = 9.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        if (logs.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.History,
                        contentDescription = null,
                        modifier = Modifier.size(64.dp),
                        tint = MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        "No History Recorded",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Send messages via Campaigns. Real-time logging of individual customer deliveries will display here.",
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(logs, key = { it.id }) { log ->
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = log.contactName,
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = log.phone,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = log.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            // Elegant status badge
                            val badgeColor = if (log.status.startsWith("SENT")) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.errorContainer
                            }
                            val badgeTextColor = if (log.status.startsWith("SENT")) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                            SuggestionChip(
                                onClick = {},
                                label = { Text(log.status, fontSize = 10.sp, fontWeight = FontWeight.Bold) },
                                colors = SuggestionChipDefaults.suggestionChipColors(
                                    containerColor = badgeColor,
                                    labelColor = badgeTextColor
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

data class DeviceContact(
    val name: String,
    val phone: String,
    val isSelected: Boolean = false
)

fun fetchDeviceContacts(context: Context): List<DeviceContact> {
    val contactList = mutableListOf<DeviceContact>()
    val contentResolver = context.contentResolver
    val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
    val projection = arrayOf(
        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
        ContactsContract.CommonDataKinds.Phone.NUMBER
    )
    
    try {
        val cursor = contentResolver.query(uri, projection, null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")
        cursor?.use {
            val nameIndex = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numberIndex = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            
            while (it.moveToNext()) {
                if (nameIndex >= 0 && numberIndex >= 0) {
                    val name = it.getString(nameIndex) ?: "Unknown"
                    var number = it.getString(numberIndex) ?: ""
                    // Clean number (remove spaces, dashes, parentheses)
                    number = number.replace(" ", "").replace("-", "").replace("(", "").replace(")", "")
                    if (number.isNotBlank()) {
                        contactList.add(DeviceContact(name = name, phone = number))
                    }
                }
            }
        }
    } catch (e: Exception) {
        e.printStackTrace()
    }
    return contactList.distinctBy { it.phone }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WaChatsScreen(viewModel: AppViewModel) {
    val context = LocalContext.current
    val scrapedChats by viewModel.scrapedChats.collectAsState()
    
    // Loaded contacts to map names to phones
    var deviceContacts by remember { mutableStateOf<List<DeviceContact>>(emptyList()) }
    LaunchedEffect(key1 = true) {
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (hasPermission) {
            deviceContacts = fetchDeviceContacts(context)
        }
    }

    var filterCategory by remember { mutableStateOf("ALL") } // "ALL", "SENT", "BLUE_MARK", "GREY_MARK", "UNREAD"
    var searchQuery by remember { mutableStateOf("") }
    
    var showCreateGroupDialog by remember { mutableStateOf(false) }
    var newGroupName by remember { mutableStateOf("") }

    // Advanced analytics
    val totalChatsCount = scrapedChats.size
    val unreadChatsCount = scrapedChats.count { it.isUnread }
    val sentChatsCount = scrapedChats.count { it.isSentByMe }
    val blueMarkChatsCount = scrapedChats.count { it.isReadByThem }
    val greyMarkChatsCount = sentChatsCount - blueMarkChatsCount

    // Percentages
    val readRate = if (sentChatsCount > 0) (blueMarkChatsCount.toFloat() / sentChatsCount * 100).toInt() else 0
    val unreadRate = if (totalChatsCount > 0) (unreadChatsCount.toFloat() / totalChatsCount * 100).toInt() else 0

    // Filter scraped chats
    val filteredChats = scrapedChats.filter { chat ->
        val matchesQuery = chat.name.contains(searchQuery, ignoreCase = true) || 
                           chat.lastMessage.contains(searchQuery, ignoreCase = true)
        val matchesCategory = when (filterCategory) {
            "SENT" -> chat.isSentByMe
            "BLUE_MARK" -> chat.isReadByThem
            "GREY_MARK" -> chat.isSentByMe && !chat.isReadByThem
            "UNREAD" -> chat.isUnread
            else -> true
        }
        matchesQuery && matchesCategory
    }

    val selectedCount = filteredChats.count { it.isSelected }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        // Executive Analytics & KPI Cards
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceColorAtElevation(2.dp)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    "REAL-TIME WHATSAPP INSIGHTS",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(12.dp))
                
                // KPIs grid
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text("Scanned", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("$totalChatsCount", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black)
                    }
                    Column {
                        Text("Unread", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("$unreadChatsCount", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.error)
                    }
                    Column {
                        Text("Blue Mark", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("$blueMarkChatsCount", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary)
                    }
                    Column {
                        Text("Read Rate", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("$readRate%", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.secondary)
                    }
                }
                
                Spacer(modifier = Modifier.height(16.dp))
                
                // Read rate progress bar
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Campaign Conversion / Blue Tick Rate", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                        Text("$readRate% ($blueMarkChatsCount of $sentChatsCount)", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { if (sentChatsCount > 0) blueMarkChatsCount.toFloat() / sentChatsCount else 0f },
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Action buttons to launch/scrape
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            var started = false
                            val launchIntent = context.packageManager.getLaunchIntentForPackage("com.whatsapp")
                                ?: context.packageManager.getLaunchIntentForPackage("com.whatsapp.w4b")
                            if (launchIntent != null) {
                                try {
                                    context.startActivity(launchIntent)
                                    started = true
                                } catch (e: Exception) {
                                    // Ignore and try other methods
                                }
                            }
                            
                            if (!started) {
                                try {
                                    val intent = Intent(Intent.ACTION_MAIN).apply {
                                        addCategory(Intent.CATEGORY_LAUNCHER)
                                        setPackage("com.whatsapp")
                                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                    }
                                    context.startActivity(intent)
                                    started = true
                                } catch (e: Exception) {
                                    try {
                                        val intent = Intent(Intent.ACTION_MAIN).apply {
                                            addCategory(Intent.CATEGORY_LAUNCHER)
                                            setPackage("com.whatsapp.w4b")
                                            flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                        }
                                        context.startActivity(intent)
                                        started = true
                                    } catch (e2: Exception) {
                                        try {
                                            val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://api.whatsapp.com"))
                                            intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                            context.startActivity(intent)
                                            started = true
                                        } catch (e3: Exception) {
                                            // Failed
                                        }
                                    }
                                }
                            }

                            if (started) {
                                Toast.makeText(context, "Scraper Mode Active! Scroll the WhatsApp list to scan.", Toast.LENGTH_LONG).show()
                            } else {
                                Toast.makeText(context, "WhatsApp is not installed!", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.weight(1f).testTag("open_whatsapp_scraper"),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                    ) {
                        Icon(imageVector = Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Scroll & Scrape WA", fontSize = 12.sp)
                    }
                    
                    OutlinedButton(
                        onClick = {
                            viewModel.setAllScrapedChatsSelected(false)
                            Toast.makeText(context, "Cleared Scraped list selections", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.testTag("clear_scraped_list_selections")
                    ) {
                        Icon(imageVector = Icons.Default.ClearAll, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Reset Select", fontSize = 12.sp)
                    }
                }
            }
        }

        // Search Bar
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Search by name, message, keyword...") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Default.Close, contentDescription = "Clear search")
                    }
                }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("scraped_search_input"),
            shape = RoundedCornerShape(12.dp)
        )
        Spacer(modifier = Modifier.height(12.dp))

        // Custom Horizontal scrollable filters
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f)) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    item {
                        FilterChip(
                            selected = filterCategory == "ALL",
                            onClick = { filterCategory = "ALL" },
                            label = { Text("All ($totalChatsCount)") },
                            modifier = Modifier.testTag("filter_all")
                        )
                    }
                    item {
                        FilterChip(
                            selected = filterCategory == "UNREAD",
                            onClick = { filterCategory = "UNREAD" },
                            label = { Text("Unread ($unreadChatsCount)") },
                            modifier = Modifier.testTag("filter_unread"),
                            leadingIcon = {
                                if (unreadChatsCount > 0) {
                                    Icon(Icons.Default.Circle, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(8.dp))
                                }
                            }
                        )
                    }
                    item {
                        FilterChip(
                            selected = filterCategory == "SENT",
                            onClick = { filterCategory = "SENT" },
                            label = { Text("Sent ($sentChatsCount)") },
                            modifier = Modifier.testTag("filter_sent")
                        )
                    }
                    item {
                        FilterChip(
                            selected = filterCategory == "BLUE_MARK",
                            onClick = { filterCategory = "BLUE_MARK" },
                            label = { Text("Blue Tick ($blueMarkChatsCount)") },
                            modifier = Modifier.testTag("filter_blue_mark")
                        )
                    }
                    item {
                        FilterChip(
                            selected = filterCategory == "GREY_MARK",
                            onClick = { filterCategory = "GREY_MARK" },
                            label = { Text("Grey Tick ($greyMarkChatsCount)") },
                            modifier = Modifier.testTag("filter_grey_mark")
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))

        // Advanced Multi-Selection Dropdowns/Buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "$selectedCount of ${filteredChats.size} Selected",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (filterCategory != "ALL") {
                    Text(
                        text = "Viewing: $filterCategory category",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            
            // Advanced selection menu shortcuts
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = { viewModel.setAllScrapedChatsSelected(true) { filteredChats.contains(it) } },
                    modifier = Modifier.testTag("select_all_scraped")
                ) {
                    Text("Select All", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                
                VerticalDivider(modifier = Modifier.height(16.dp).align(Alignment.CenterVertically))

                TextButton(
                    onClick = {
                        // Inverse Selection algorithm
                        val currentList = WhatsAppAutomationService.scrapedChats.value.map { chat ->
                            if (filteredChats.contains(chat)) {
                                chat.copy(isSelected = !chat.isSelected)
                            } else {
                                chat
                            }
                        }
                        WhatsAppAutomationService.scrapedChats.value = currentList
                        Toast.makeText(context, "Selection Inverted", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.testTag("invert_selection_scraped")
                ) {
                    Text("Invert", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                
                VerticalDivider(modifier = Modifier.height(16.dp).align(Alignment.CenterVertically))

                TextButton(
                    onClick = { viewModel.setAllScrapedChatsSelected(false) { filteredChats.contains(it) } },
                    modifier = Modifier.testTag("clear_all_scraped")
                ) {
                    Text("Clear", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Scraped Chat List
        if (filteredChats.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(24.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ChatBubbleOutline,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "No scanned chats match this criteria.",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Make sure the Accessibility Service is ON. Open WhatsApp, scroll your chat list up/down, and they will populate here instantly!",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filteredChats) { chat ->
                    val isChecked = chat.isSelected
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.toggleScrapedChatSelected(chat.name) }
                            .testTag("scraped_chat_item_${chat.name}"),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isChecked) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                            }
                        ),
                        border = if (isChecked) {
                            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                        } else null,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = isChecked,
                                onCheckedChange = { viewModel.toggleScrapedChatSelected(chat.name) },
                                modifier = Modifier.testTag("scraped_chat_cb_${chat.name}")
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = chat.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    // High-polish Status badges
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        if (chat.isUnread) {
                                            SuggestionChip(
                                                onClick = {},
                                                label = { Text("Unread", fontSize = 9.sp) },
                                                colors = SuggestionChipDefaults.suggestionChipColors(
                                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                                    labelColor = MaterialTheme.colorScheme.onErrorContainer
                                                ),
                                                border = null
                                            )
                                        }
                                        if (chat.isSentByMe) {
                                            SuggestionChip(
                                                onClick = {},
                                                label = {
                                                    Text(
                                                        text = if (chat.isReadByThem) "Blue Tick" else "Sent",
                                                        fontSize = 9.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                },
                                                colors = SuggestionChipDefaults.suggestionChipColors(
                                                    containerColor = if (chat.isReadByThem) {
                                                        MaterialTheme.colorScheme.primaryContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.secondaryContainer
                                                    },
                                                    labelColor = if (chat.isReadByThem) {
                                                        MaterialTheme.colorScheme.onPrimaryContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.onSecondaryContainer
                                                    }
                                                ),
                                                border = null
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = chat.lastMessage.ifEmpty { "(No message content)" },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Create Campaign Group Action Button
        Button(
            onClick = {
                if (selectedCount == 0) {
                    Toast.makeText(context, "Please select at least one contact!", Toast.LENGTH_SHORT).show()
                } else {
                    showCreateGroupDialog = true
                }
            },
            enabled = selectedCount > 0,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("save_scraped_group_button"),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(imageVector = Icons.Default.GroupAdd, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Create Campaign Group from Selected ($selectedCount)", fontWeight = FontWeight.Bold)
        }
    }

    // New Group Dialog
    if (showCreateGroupDialog) {
        AlertDialog(
            onDismissRequest = { showCreateGroupDialog = false },
            title = { Text("Save as Contact Group") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "This will match selected contact names to device contacts and save them as a custom group for broadcasting campaigns.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = newGroupName,
                        onValueChange = { newGroupName = it },
                        label = { Text("Group Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("new_group_name_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (newGroupName.isBlank()) {
                            Toast.makeText(context, "Please enter a group name!", Toast.LENGTH_SHORT).show()
                        } else {
                            val selected = scrapedChats.filter { it.isSelected }
                            viewModel.saveScrapedChatsToGroup(newGroupName.trim(), selected, deviceContacts)
                            Toast.makeText(context, "Group '$newGroupName' created successfully!", Toast.LENGTH_SHORT).show()
                            showCreateGroupDialog = false
                            newGroupName = ""
                            // Switch back to groups tab
                            viewModel.currentTab.value = 2
                        }
                    },
                    modifier = Modifier.testTag("confirm_create_scraped_group")
                ) {
                    Text("Save Group")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateGroupDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

