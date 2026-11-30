package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.auth.AuthScreen
import com.example.auth.authStateFlow
import com.example.auth.signOut
import com.example.data.ChatRepository
import com.example.data.model.FriendRequestStatus
import com.example.data.model.UiState
import com.example.ui.components.CreateGroupDialog
import com.example.ui.components.EditProfileDialog
import com.example.ui.components.JoinGroupDialog
import com.example.ui.screens.ChatDetailScreen
import com.example.ui.screens.ChatsListScreen
import com.example.ui.screens.FriendsScreen
import com.example.ui.screens.ProfileScreen
import com.example.ui.theme.PapoTheme
import com.example.ui.viewmodel.ChatDetailViewModel
import com.example.ui.viewmodel.MainViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch

const val ROUTE_CHATS = "chats"
const val ROUTE_FRIENDS = "friends"
const val ROUTE_PROFILE = "profile"
const val ROUTE_CHAT_DETAIL = "chat/{chatId}"

private data class TopLevelTab(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val TopLevelTabs = listOf(
    TopLevelTab(
        route = ROUTE_CHATS,
        labelRes = R.string.nav_chats,
        selectedIcon = Icons.Rounded.ChatBubble,
        unselectedIcon = Icons.Outlined.ChatBubbleOutline,
        testTag = "nav_tab_chats"
    ),
    TopLevelTab(
        route = ROUTE_FRIENDS,
        labelRes = R.string.nav_friends,
        selectedIcon = Icons.Rounded.Group,
        unselectedIcon = Icons.Outlined.Group,
        testTag = "nav_tab_friends"
    ),
    TopLevelTab(
        route = ROUTE_PROFILE,
        labelRes = R.string.nav_profile,
        selectedIcon = Icons.Rounded.Person,
        unselectedIcon = Icons.Outlined.PersonOutline,
        testTag = "nav_tab_profile"
    )
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PapoTheme {
                AppNavigation()
            }
        }
    }
}

@Composable
fun AppNavigation() {
    val auth = Firebase.auth
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val user = currentUser

    if (user == null) {
        AuthScreen(onAuthSuccess = {})
    } else {
        key(user.uid) {
            AuthenticatedPapoApp(user = user)
        }
    }
}

@Composable
private fun AuthenticatedPapoApp(user: FirebaseUser) {
    val currentUserId = user.uid
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember { CredentialManager.create(context) }

    val mainViewModel: MainViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                MainViewModel(ChatRepository(db), currentUserId)
            }
        }
    )

    LaunchedEffect(currentUserId) {
        mainViewModel.bootstrapProfile(user)
    }

    val myProfileState by mainViewModel.myProfileState.collectAsStateWithLifecycle()
    val chatsState by mainViewModel.chatsState.collectAsStateWithLifecycle()
    val friendshipsState by mainViewModel.friendshipsState.collectAsStateWithLifecycle()
    val friendRequestsState by mainViewModel.friendRequestsState.collectAsStateWithLifecycle()
    val actionMessage by mainViewModel.actionMessage.collectAsStateWithLifecycle()
    val isBusy by mainViewModel.isBusy.collectAsStateWithLifecycle()

    val myProfile = (myProfileState as? UiState.Success)?.data
    val incomingRequestCount = ((friendRequestsState as? UiState.Success)?.data ?: emptyList())
        .count { it.toUid == currentUserId && it.parsedStatus() == FriendRequestStatus.PENDING }

    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val showTopLevelNav = currentRoute in TopLevelTabs.map { it.route }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(actionMessage) {
        actionMessage?.let {
            snackbarHostState.showSnackbar(it)
            mainViewModel.clearActionMessage()
        }
    }

    var showCreateGroupDialog by remember { mutableStateOf(false) }
    var showJoinGroupDialog by remember { mutableStateOf(false) }
    var showEditProfileDialog by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (showTopLevelNav && !useNavRail) {
                    NavigationBar {
                        TopLevelTabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    val icon = if (selected) tab.selectedIcon else tab.unselectedIcon
                                    if (tab.route == ROUTE_FRIENDS && incomingRequestCount > 0) {
                                        BadgedBox(badge = { Badge { Text("$incomingRequestCount") } }) {
                                            Icon(icon, contentDescription = stringResource(tab.labelRes))
                                        }
                                    } else {
                                        Icon(icon, contentDescription = stringResource(tab.labelRes))
                                    }
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }
            },
            contentWindowInsets = if (showTopLevelNav) {
                ScaffoldDefaults.contentWindowInsets
            } else {
                WindowInsets(0, 0, 0, 0)
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (showTopLevelNav && useNavRail) {
                    NavigationRail {
                        TopLevelTabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    val icon = if (selected) tab.selectedIcon else tab.unselectedIcon
                                    if (tab.route == ROUTE_FRIENDS && incomingRequestCount > 0) {
                                        BadgedBox(badge = { Badge { Text("$incomingRequestCount") } }) {
                                            Icon(icon, contentDescription = stringResource(tab.labelRes))
                                        }
                                    } else {
                                        Icon(icon, contentDescription = stringResource(tab.labelRes))
                                    }
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = ROUTE_CHATS,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(ROUTE_CHATS) {
                        ChatsListScreen(
                            currentUserId = currentUserId,
                            chatsState = chatsState,
                            friendshipsState = friendshipsState,
                            onOpenChat = { chatId -> navController.navigate("chat/$chatId") },
                            onCreateGroupClick = { showCreateGroupDialog = true },
                            onJoinGroupClick = { showJoinGroupDialog = true },
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }

                    composable(ROUTE_FRIENDS) {
                        FriendsScreen(
                            currentUserId = currentUserId,
                            myProfile = myProfile,
                            friendshipsState = friendshipsState,
                            friendRequestsState = friendRequestsState,
                            isBusy = isBusy,
                            onSendFriendRequest = { code ->
                                myProfile?.let { mainViewModel.sendFriendRequest(code, it) }
                            },
                            onRespondRequest = { req, accept ->
                                mainViewModel.respondToRequest(req, accept) { chatId ->
                                    navController.navigate("chat/$chatId")
                                }
                            },
                            onOpenChat = { chatId -> navController.navigate("chat/$chatId") },
                            onShowMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }

                    composable(ROUTE_PROFILE) {
                        ProfileScreen(
                            profile = myProfile,
                            email = user.email,
                            onEditProfileClick = { showEditProfileDialog = true },
                            onSignOutClick = {
                                signOut(
                                    credentialManager = credentialManager,
                                    scope = scope,
                                    onBeforeAuthSignOut = {
                                        mainViewModel.markOfflineBeforeSignOut()
                                    }
                                )
                            },
                            onShowMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }

                    composable(
                        route = ROUTE_CHAT_DETAIL,
                        arguments = listOf(navArgument("chatId") { type = NavType.StringType })
                    ) { backStackEntry ->
                        val chatId = backStackEntry.arguments?.getString("chatId").orEmpty()
                        val detailViewModel: ChatDetailViewModel = viewModel(
                            key = "${currentUserId}_$chatId",
                            factory = viewModelFactory {
                                initializer {
                                    val app = checkNotNull(this[APPLICATION_KEY])
                                    val databaseId = app.getString(R.string.firestore_database_id)
                                    val db = FirebaseFirestore.getInstance(databaseId)
                                    ChatDetailViewModel(ChatRepository(db), chatId, currentUserId)
                                }
                            }
                        )
                        ChatDetailScreen(
                            viewModel = detailViewModel,
                            currentUserId = currentUserId,
                            myProfile = myProfile,
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }
        }
    }

    if (showCreateGroupDialog && myProfile != null) {
        val friends = (friendshipsState as? UiState.Success)?.data ?: emptyList()
        CreateGroupDialog(
            myUid = currentUserId,
            friends = friends,
            onDismiss = { showCreateGroupDialog = false },
            onCreate = { title, selected ->
                showCreateGroupDialog = false
                mainViewModel.createGroupChat(title, selected, myProfile) { chatId ->
                    navController.navigate("chat/$chatId")
                }
            }
        )
    }

    if (showJoinGroupDialog && myProfile != null) {
        JoinGroupDialog(
            onDismiss = { showJoinGroupDialog = false },
            onJoin = { code ->
                showJoinGroupDialog = false
                mainViewModel.joinGroupByCode(code, myProfile) { chatId ->
                    navController.navigate("chat/$chatId")
                }
            }
        )
    }

    if (showEditProfileDialog && myProfile != null) {
        EditProfileDialog(
            profile = myProfile,
            onDismiss = { showEditProfileDialog = false },
            onSave = { name, bio, online ->
                showEditProfileDialog = false
                mainViewModel.updateProfile(myProfile, name, bio, online)
            }
        )
    }
}
