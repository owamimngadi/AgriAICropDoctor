package com.example.agri_aicropdoctor

import android.graphics.*
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import coil.compose.rememberAsyncImagePainter
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel



// ---------------- MAIN ACTIVITY ----------------

class MainActivity : ComponentActivity() {

    private val db = FirebaseFirestore.getInstance()
    private val auth = FirebaseAuth.getInstance()
    private lateinit var interpreter: Interpreter

    private val apiKey = "7adddfce8ac2d4b8611a09a2520c0b48"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        interpreter = Interpreter(loadModel())

        setContent {
            App()
        }
    }

    // ---------------- MODEL ----------------

    private fun loadModel(): ByteBuffer {
        val fileDescriptor = assets.openFd("plant_model.tflite")
        val inputStream = FileInputStream(fileDescriptor.fileDescriptor)
        val fileChannel = inputStream.channel

        return fileChannel.map(
            FileChannel.MapMode.READ_ONLY,
            fileDescriptor.startOffset,
            fileDescriptor.declaredLength
        )
    }

    private fun bitmapToByteBuffer(bitmap: Bitmap): ByteBuffer {
        val resized = Bitmap.createScaledBitmap(bitmap, 224, 224, true)

        val input = ByteBuffer.allocateDirect(4 * 224 * 224 * 3)
        input.order(ByteOrder.nativeOrder())

        val pixels = IntArray(224 * 224)
        resized.getPixels(pixels, 0, 224, 0, 0, 224, 224)

        for (p in pixels) {
            input.putFloat(((p shr 16) and 0xFF) / 255f)
            input.putFloat(((p shr 8) and 0xFF) / 255f)
            input.putFloat((p and 0xFF) / 255f)
        }

        return input
    }

    fun predict(bitmap: Bitmap): Pair<String, Float> {
        val input = bitmapToByteBuffer(bitmap)
        val output = Array(1) { FloatArray(2) }

        interpreter.run(input, output)

        val labels = arrayOf("Tomato_Early_blight", "Tomato_healthy")
        val index = if (output[0][0] > output[0][1]) 0 else 1

        return Pair(labels[index], output[0][index])
    }

    private fun getAdvice(result: String): String {
        return when (result) {
            "Tomato_healthy" -> "Plant is healthy"
            "Tomato_Early_blight" -> "Remove infected leaves + apply fungicide"
            else -> "Try again"
        }
    }

    private fun saveRecord(name: String, result: String) {
        val data = hashMapOf(
            "name" to name,
            "result" to result,
            "timestamp" to System.currentTimeMillis()
        )
        db.collection("plants").add(data)
    }

    private fun deleteRecord(id: String) {
        db.collection("plants").document(id).delete()
    }

    private fun updateRecord(id: String, currentResult: String) {

        val newResult =
            if (currentResult == "Tomato_healthy") {
                "Tomato_Early_blight"
            } else {
                "Tomato_healthy"
            }

        db.collection("plants")
            .document(id)
            .update("result", newResult)
    }

    private fun saveProfile(
        name: String,
        surname: String,
        username: String,
        email: String,
        imageUrl: String?
    ) {
        val userId = auth.currentUser?.uid ?: return

        val data = hashMapOf(
            "name" to name,
            "surname" to surname,
            "username" to username,
            "email" to email,
            "imageUrl" to imageUrl
        )

        db.collection("users").document(userId).set(data)
    }

    private fun loadProfile(onLoaded: (String, String, String?) -> Unit) {
        val userId = auth.currentUser?.uid ?: return

        db.collection("users").document(userId)
            .get()
            .addOnSuccessListener {
                val name = it.getString("name") ?: ""
                val email = it.getString("email") ?: ""
                val image = it.getString("imageUrl")
                onLoaded(name, email, image)
            }
    }
    private fun logout(onLoggedOut: () -> Unit) {
        FirebaseAuth.getInstance().signOut()
        onLoggedOut()
    }

    // ---------------- WEATHER ----------------

    private suspend fun getWeather(): String {
        return try {
            val response = RetrofitInstance.api.getAgroWeather(
                lat = -29.8587,
                lon = 31.0218,
                apiKey = "7adddfce8ac2d4b8611a09a2520c0b48"
            )
            "🌡 ${response.main.temp}°C"
        } catch (e: Exception) {
            "Weather error"
        }
    }


    // ---------------- UI ----------------

    @Composable
    fun App() {

        var screen by remember { mutableStateOf("welcome") }
        var image by remember { mutableStateOf<Bitmap?>(null) }
        var result by remember { mutableStateOf<Pair<String, Float>?>(null) }
        var weather by remember { mutableStateOf("Loading weather...") }
        var userName by remember { mutableStateOf("") }
        var records by remember { mutableStateOf(listOf<Record>()) }

        LaunchedEffect(Unit) {
            loadProfile { name, _, _ ->
                userName = name
            }
        }
        LaunchedEffect(Unit) {
            weather = getWeather()
        }
        LaunchedEffect(Unit) {
            db.collection("plants").addSnapshotListener { value, _ ->
                val list = mutableListOf<Record>()
                value?.forEach {
                    list.add(
                        Record(
                            id = it.id,
                            name = it.getString("name") ?: "",
                            result = it.getString("result") ?: ""
                        )
                    )
                }
                records = list
            }
        }

        when (screen) {
            "welcome" -> WelcomeScreen { screen = "login" }

            "login" -> LoginScreen(
                onLoginSuccess = { screen = "home" },
                onRegisterClick = { screen = "register" },
                onForgotPasswordClick = { screen = "forgotPassword" }
            )

            "register" -> RegisterScreen(
                onRegisterSuccess = { screen = "login" }
            )

            "forgotPassword" -> ForgotPasswordScreen(
                onBack = { screen = "login" }
            )

            "home" -> HomeScreen(
                onScan = { screen = "scan" },
                onRecords = { screen = "records" },
                onProfile = { screen = "profile" },
                onWeather = { screen = "weather" },
                onLogout = {
                    FirebaseAuth.getInstance().signOut()
                    screen = "login"
                },
                userName = userName
            )

            "weather" -> WeatherScreen(onBack = { screen = "home" })

            "scan" -> ScanScreen(
                onBack = { screen = "home" },
                onImageReady = { bitmap ->
                    image = bitmap
                    result = predict(bitmap)
                    screen = "result"
                    saveRecord("Plant", result!!.first)
                }
            )

            "result" -> ResultScreen(image, result) {
                screen = "home"
            }

            "records" -> RecordsScreen(
                records = records,
                onBack = { screen = "home" },
                onDelete = { deleteRecord(it) },
                onUpdate = { id, result ->
                    updateRecord(id, result)
                })

            "profile" -> ProfileScreen(
                onBack = { screen = "home" },

                onSave = { name, email, image ->

                    val safeName = name ?: ""
                    val safeEmail = email ?: ""

                    saveProfile(
                        safeName,
                        "",
                        "",
                        safeEmail,
                        image
                    )

                    userName = safeName
                    screen = "home"
                },

                loadProfile = { callback ->
                    loadProfile(callback)
                }
            )
        }
    }
    @Composable
    fun WelcomeScreen(onStart: () -> Unit) {

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFF0F3D2E),
                            Color(0xFF1B5E20)
                        )
                    )
                )
        ) {

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {

                Spacer(modifier = Modifier.height(40.dp))

                // 🌿 LOGO
                Text(
                    text = "🌱",
                    fontSize = 48.sp
                )

                Spacer(modifier = Modifier.height(8.dp))

                // TITLE
                Text(
                    text = "AgriAI\nCrop Doctor",
                    fontSize = 28.sp,
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(8.dp))

                // SUBTITLE
                Text(
                    text = "AI-Powered Crop Disease\nDetection & Management",
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(30.dp))

                // 📱 IMAGE (THIS IS THE KEY PART)
                Image(
                    painter = painterResource(id = R.drawable.welcome_phone),
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp),
                    contentScale = ContentScale.Fit
                )

                Spacer(modifier = Modifier.weight(1f))

                // 🚀 BUTTON
                Button(
                    onClick = onStart,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(55.dp),
                    shape = RoundedCornerShape(30.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF66BB6A)
                    )
                ) {
                    Text("Get Started", fontSize = 16.sp)
                }

                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }

    // ---------------- HOME ----------------
    @Composable
    fun HomeScreen(
        onScan: () -> Unit,
        onRecords: () -> Unit,
        onProfile: () -> Unit,
        onWeather: () -> Unit,
        onLogout: () -> Unit,
        userName: String

    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
        ) {

            // 👋 Header
            Text(
                text = "Hello, $userName 👋",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold
            )

            Text(
                text = "Let’s keep your crops healthy 🌱",
                color = Color.Gray
            )

            Spacer(modifier = Modifier.height(20.dp))

            Text("AgriAI 🌱", fontSize = 28.sp, fontWeight = FontWeight.Bold)

            Spacer(modifier = Modifier.height(10.dp))

            Button(onClick = onWeather) {Text("Weather")}

            Spacer(modifier = Modifier.height(20.dp))

            Button(onClick = onScan) {
                Text("Scan Plant")
            }

            Spacer(modifier = Modifier.height(20.dp))

            // 📷 ACTION CARDS
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {

                ActionCard(
                    title = "Scan Plant",
                    desc = "Detect disease",
                    emoji = "📷",
                    color = Color(0xFF4CAF50),
                    onClick = onScan,
                    modifier = Modifier.weight(1f)
                )

                ActionCard(
                    title = "My Records",
                    desc = "View your plant history",
                    emoji = "📄",
                    color = Color(0xFF66BB6A),
                    onClick = onRecords,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 👤 PROFILE CARD
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onProfile() },
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFFE8F5E9))
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("👤", fontSize = 28.sp)
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text("Profile", fontWeight = FontWeight.Bold)
                        Text("View your details", fontSize = 12.sp)
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // 📊 STATS
            Text(
                "Quick Stats",
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp



            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(modifier = Modifier.weight(1f)) {
                    StatCard("12", "Scans")
                }
                Box(modifier = Modifier.weight(1f)) {
                    StatCard("3", "Diseases")
                }
                Box(modifier = Modifier.weight(1f)) {
                    StatCard("9", "Saved")
                }
            }
            IconButton(onClick = onLogout) {
                Text("🚪 Logout")
            }
        }
    }
    @Composable
    fun ActionCard(
    title: String,
    desc: String,
    emoji: String,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .height(120.dp)
            .clickable { onClick() },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = color)
    ) {
        Column(
            modifier = Modifier
                .padding(16.dp)
                .fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text(emoji, fontSize = 28.sp)
            Column {
                Text(title, color = Color.White, fontWeight = FontWeight.Bold)
                Text(desc, color = Color.White, fontSize = 12.sp)
            }
        }
    }
}

@Composable
fun StatCard(number: String, label: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(number, fontWeight = FontWeight.Bold)
            Text(label)
        }
    }
}

@Composable
fun ScanScreen(
    onBack: () -> Unit,
    onImageReady: (Bitmap) -> Unit
) {

    val context = LocalContext.current
    var preview by remember { mutableStateOf<Bitmap?>(null) }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicturePreview()
    ) {
        it?.let {
            preview = it
            onImageReady(it)

        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            val stream = context.contentResolver.openInputStream(it)
            val bmp = BitmapFactory.decodeStream(stream)
            preview = bmp
            bmp?.let { onImageReady(it) }
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0D3B2E))
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp)
    ) {

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "←", color = Color.White, fontSize = 20.sp,
                modifier = Modifier.clickable { onBack() })
            Spacer(modifier = Modifier.width(10.dp))
            Text("Scan Plant", color = Color.White, fontSize = 18.sp)
        }
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            "Take a clear photo of the affected leaf.",
            color = Color.White,
        )
        Spacer(modifier = Modifier.height(20.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(400.dp)
                .background(Color.DarkGray, shape = RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center
        ) {
            preview?.let {
                Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } ?: Text("No image", color = Color.White)
        }
        Spacer(modifier = Modifier.height(20.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            Button(onClick = { cameraLauncher.launch(null) }) {
                Text("Capture")
            }
            Button(onClick = { galleryLauncher.launch("image/*") }) {
                Text("Upload")
            }
        }
    }
}
    data class Record(val id: String, val name: String, val result: String)
// ---------------- RESULT SCREEN ----------------

@Composable
fun ResultScreen(
    image: Bitmap?,
    result: Pair<String, Float>?,
    onBack: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {

        image?.let {
            Image(it.asImageBitmap(), null, modifier = Modifier.size(200.dp))
        }

        result?.let {
            Text("Result: ${it.first}")
            Text("Confidence: ${(it.second * 100).toInt()}%")
            Text("Advice: ${getAdvice(it.first)}")
        }

        Button(onClick = onBack) {
            Text("Back")
        }
    }
}

    @Composable
    fun RecordsScreen(
        records: List<Record>,
        onBack: () -> Unit,
        onDelete: (String) -> Unit,
        onUpdate: (String, String) -> Unit
    ) {
        Column(Modifier.padding(20.dp)) {

            Button(onClick = onBack) { Text("Back") }

            if (records.isEmpty()) {
                Text("No records yet")
            }

            records.forEach { record ->
                Card(
                    Modifier
                        .fillMaxWidth()
                        .padding(8.dp)
                ) {
                    Column(Modifier.padding(10.dp)) {
                        Text("Plant: ${record.name}")
                        Text("Result: ${record.result}")

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { onUpdate(record.id, record.result) }) {
                                Text("Update")
                            }
                            Button(onClick = { onDelete(record.id) }) {
                                Text("Delete")
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun LoginScreen(
        onLoginSuccess: () -> Unit,
        onRegisterClick: () -> Unit,
        onForgotPasswordClick: () -> Unit
    ) {
        val auth = FirebaseAuth.getInstance()
        val context = LocalContext.current

        var email by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }

        Column(Modifier.padding(20.dp)) {
            Text("Login", fontSize = 24.sp)

            TextField(
                value = email,
                onValueChange = { email = it },
                label = { Text("Email/Username") })
            TextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Password") })

            Button(onClick = {
                if (email.isBlank() || password.isBlank()) {
                    Toast.makeText(context, "Enter email and password", Toast.LENGTH_SHORT)
                        .show()
                    return@Button
                }

                auth.signInWithEmailAndPassword(email, password)
                    .addOnSuccessListener {
                        onLoginSuccess()
                    }
                    .addOnFailureListener {
                        android.util.Log.e("LOGIN_ERROR", it.message ?: "null")
                        Toast.makeText(context, it.message ?: "Login failed", Toast.LENGTH_LONG)
                            .show()
                    }

            }) {
                Text("Login")
            }

            TextButton(
                onClick = onRegisterClick
            ) {
                Text("Create Account")
            }

            Button(onClick = onForgotPasswordClick) {
                Text("Forgot Password")
            }
        }
    }

    @Composable
    fun RegisterScreen(
        onRegisterSuccess: () -> Unit
    ) {
        val auth = FirebaseAuth.getInstance()
        val db = FirebaseFirestore.getInstance()
        val context = LocalContext.current

        var name by remember { mutableStateOf("") }
        var surname by remember { mutableStateOf("") }
        var username by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        var phone by remember { mutableStateOf("") }
        var email by remember { mutableStateOf("") }

        Column(Modifier.padding(20.dp)) {

            Text("Register", fontSize = 24.sp)

            TextField(name, { name = it }, label = { Text("Name") })
            TextField(surname, { surname = it }, label = { Text("Surname") })
            TextField(username, { username = it }, label = { Text("Username") })
            TextField(email, { email = it }, label = { Text("Email") })
            TextField(phone, { phone = it }, label = { Text("Phone") })
            TextField(password, { password = it }, label = { Text("Password") })

            Button(onClick = {

                if (email.isBlank() || password.isBlank()) {
                    Toast.makeText(context, "Email + Password required", Toast.LENGTH_SHORT)
                        .show()
                    return@Button
                }

                auth.createUserWithEmailAndPassword(email, password)
                    .addOnSuccessListener { res ->

                        val uid = res.user?.uid

                        if (uid == null) {
                            Toast.makeText(context, "User ID null", Toast.LENGTH_SHORT).show()
                            return@addOnSuccessListener
                        }

                        val data = hashMapOf(
                            "name" to name,
                            "surname" to surname,
                            "username" to username,
                            "email" to email,
                            "phone" to phone
                        )

                        db.collection("users").document(uid)
                            .set(data)
                            .addOnSuccessListener {
                                Toast.makeText(
                                    context,
                                    "Registered successfully",
                                    Toast.LENGTH_SHORT
                                ).show()
                                onRegisterSuccess()
                            }
                            .addOnFailureListener {
                                Toast.makeText(
                                    context,
                                    "Firestore error: ${it.message}",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                    }
                    .addOnFailureListener {
                        android.util.Log.e("REGISTER_ERROR", it.message ?: "null")
                        Toast.makeText(context, it.message ?: "Auth failed", Toast.LENGTH_LONG)
                            .show()
                    }

            }) {
                Text("Create Account")
            }
        }
    }

    @Composable
    fun ForgotPasswordScreen(onBack: () -> Unit) {

        val auth = FirebaseAuth.getInstance()
        val context = LocalContext.current

        var email by remember { mutableStateOf("") }

        Column(Modifier.padding(20.dp)) {

            Text("Reset Password", fontSize = 22.sp)

            TextField(email, { email = it }, label = { Text("Enter Email") })

            Button(onClick = {
                auth.sendPasswordResetEmail(email)
                    .addOnSuccessListener {
                        Toast.makeText(context, "Email sent", Toast.LENGTH_SHORT).show()
                    }
            }) {
                Text("Send Reset Link")
            }

            Button(onClick = onBack) {
                Text("Back")
            }
        }
    }

    @Composable
    fun ProfileScreen(
        onBack: () -> Unit,
        onSave: (String, String, String?) -> Unit,
        loadProfile: ((String, String, String?) -> Unit) -> Unit
    ) {

        val context = LocalContext.current

        var name by remember { mutableStateOf("") }
        var email by remember { mutableStateOf("") }
        var imageUri by remember { mutableStateOf<Uri?>(null) }
        var loaded by remember { mutableStateOf(false) }

        // LOAD DATA
        LaunchedEffect(Unit) {
            loadProfile { n, e, img ->
                name = n
                email = e
                loaded = true
            }
        }

        // IMAGE PICKER
        val galleryLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.GetContent()
        ) { uri ->
            imageUri = uri
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {

            Text("👤 Profile", fontSize = 24.sp, fontWeight = FontWeight.Bold)

            Spacer(modifier = Modifier.height(20.dp))

            // 🖼️ PROFILE IMAGE
            Box(
                modifier = Modifier
                    .size(120.dp)
                    .clickable { galleryLauncher.launch("image/*") },
                contentAlignment = Alignment.Center
            ) {
                if (imageUri != null) {
                    Image(
                        painter = rememberAsyncImagePainter(imageUri),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text("Tap to add photo")
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            TextField(value = name, onValueChange = { name = it }, label = { Text("Name") })
            TextField(value = email, onValueChange = { email = it }, label = { Text("Email") })

            Spacer(modifier = Modifier.height(20.dp))

            Button(onClick = {
                onSave(name, email, imageUri?.toString())
            }) {
                Text("Save")
            }

            Spacer(modifier = Modifier.height(10.dp))

            Button(onClick = onBack) {
                Text("Back")
            }
        }
    }

    @Composable
    fun WeatherScreen(onBack: () -> Unit) {

        var temp by remember { mutableStateOf("Loading...") }

        LaunchedEffect(Unit) {
            try {
                val response = RetrofitInstance.api.getAgroWeather(
                    lat = -29.8587,
                    lon = 31.0218,
                    apiKey = apiKey
                )

                temp = "🌡 Temperature: ${response.main.temp}°C"

            } catch (e: Exception) {
                temp = "Error: ${e.message}"
            }
        }

        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(text = temp, fontSize = 22.sp)
                Spacer(modifier = Modifier.height(20.dp))
                Button(onClick = onBack) {
                    Text("Back")
                }
            }
        }
    }
}
