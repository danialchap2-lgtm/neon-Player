package com.neonmusic.app

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.media.MediaMetadataRetriever
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import android.media.audiofx.Equalizer
import android.media.audiofx.BassBoost
import android.media.audiofx.PresetReverb
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import android.content.ComponentName
import androidx.media3.common.Player
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class Track(val id: String, val title: String, val artist: String, val uri: String, val duration: Long = 0)
data class LyricLine(val time: Long, val text: String)

class MainActivity : ComponentActivity() {
    private var mediaController by mutableStateOf<MediaController?>(null)
    private var controllerFuture: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { NeonApp(this, mediaController) }
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener({
            try { mediaController = future.get() } catch (_: Exception) { }
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onStop() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        mediaController = null
        super.onStop()
    }
}

private val bg = Color(0xFF05050B)
private val panel = Color(0xFF11111D)
private val purple = Color(0xFF9B35FF)
private val blue = Color(0xFF168BFF)

@Composable fun NeonApp(context: Context, connectedPlayer: MediaController?) {
    if (connectedPlayer == null) {
        Box(Modifier.fillMaxSize().background(bg), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = purple)
                Text("در حال اتصال موتور پخش…", color = Color.White, modifier = Modifier.padding(top = 14.dp))
            }
        }
        return
    }
    val player = connectedPlayer
    var tracks by remember { mutableStateOf(listOf<Track>()) }
    var current by remember { mutableStateOf<Track?>(null) }
    var tab by remember { mutableStateOf("Home") }
    var favorites by remember { mutableStateOf(setOf<String>()) }
    var recent by remember { mutableStateOf(listOf<String>()) }
    var counts by remember { mutableStateOf(mapOf<String, Int>()) }
    var playlist by remember { mutableStateOf(listOf<String>()) }
    var onlineUrl by remember { mutableStateOf("") }
    var lyricLines by remember { mutableStateOf(listOf<LyricLine>()) }
    var lyricText by remember { mutableStateOf("برای دریافت متن آهنگ، ابتدا آهنگ را پخش کن.") }
    var shazamHistory by remember { mutableStateOf(listOf<String>()) }
    var identifyToken by remember { mutableStateOf("") }
    var identifyBusy by remember { mutableStateOf(false) }
    var translatedLyrics by remember { mutableStateOf("") }
    var isTranslating by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("آماده پخش") }
    var isPlaying by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var audioSessionId by remember { mutableIntStateOf(PlaybackService.audioSessionId) }
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("neon", Context.MODE_PRIVATE) }
    LaunchedEffect(Unit) {
        identifyToken = prefs.getString("audd_token", "") ?: ""
        favorites = prefs.getStringSet("favorites", emptySet())?.toSet() ?: emptySet()
        recent = prefs.getString("recent", "")!!.split("|").filter { it.isNotBlank() }
        playlist = prefs.getString("playlist", "")!!.split("|").filter { it.isNotBlank() }
        shazamHistory = prefs.getString("shazam_history", "")!!.split("\n").filter { it.isNotBlank() }
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(value: Boolean) { isPlaying = value }
            override fun onPlaybackStateChanged(state: Int) { duration = player.duration.coerceAtLeast(0) }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val md = mediaItem?.mediaMetadata
                val uri = mediaItem?.localConfiguration?.uri?.toString().orEmpty()
                if (uri.isNotBlank()) current = Track(uri, md?.title?.toString() ?: "Unknown", md?.artist?.toString() ?: "Unknown", uri, player.duration.coerceAtLeast(0))
            }
        })
        while (true) { position = player.currentPosition.coerceAtLeast(0); duration = player.duration.coerceAtLeast(0); audioSessionId = PlaybackService.audioSessionId; delay(400) }
    }
    fun saveLists() { prefs.edit().putStringSet("favorites", favorites).putString("recent", recent.joinToString("|")).putString("playlist", playlist.joinToString("|")).putString("shazam_history", shazamHistory.joinToString("\n")).apply() }
    fun play(track: Track) {
        current = track
        val metadata = MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist).build()
        player.setMediaItem(MediaItem.Builder().setUri(track.uri).setMediaMetadata(metadata).build())
        player.prepare(); player.play(); isPlaying = true
        recent = (listOf(track.id) + recent.filter { it != track.id }).take(100)
        counts = counts + (track.id to ((counts[track.id] ?: 0) + 1)); saveLists()
        status = "در حال پخش"
        scope.launch { fetchLyrics(track) { lines, plain -> lyricLines = lines; lyricText = plain } }
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (!granted) status="مجوز میکروفون داده نشد." }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) tracks = scanAudio(context) }
    LaunchedEffect(Unit) { if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED) tracks = scanAudio(context) else permission.launch(Manifest.permission.READ_MEDIA_AUDIO) }

    MaterialTheme(colorScheme = darkColorScheme(background = bg, surface = panel, primary = purple, onBackground = Color.White, onSurface = Color.White)) {
        Column(Modifier.fillMaxSize().background(bg).padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Menu, null, tint = Color.White, modifier = Modifier.size(27.dp))
                Spacer(Modifier.width(14.dp)); Text("NEON MUSIC", fontSize = 23.sp, fontWeight = FontWeight.Black, color = Color.White)
                Text(" ♛", color = purple, fontSize = 24.sp)
                Spacer(Modifier.weight(1f)); Icon(Icons.Default.Search, null, tint = Color.White); Spacer(Modifier.width(16.dp)); Icon(Icons.Default.Equalizer, null, tint = Color.White)
            }
            when (tab) {
                "Home" -> HomeScreen(current, isPlaying, position, duration, lyricText, tracks.size, onPlay = { current?.let { if (isPlaying) player.pause() else player.play() } }, onNext = { if (tracks.isNotEmpty()) play(tracks[(tracks.indexOf(current).coerceAtLeast(0)+1)%tracks.size]) }, onLyrics = { tab="Lyrics" }, onLibrary={tab="Library"})
                "Search" -> OnlineScreen(onPlayUrl={ url -> play(Track("url:"+url, url.substringAfterLast("/").ifBlank { "Online stream" }, "Online audio", url)) })
                "Library" -> LibraryScreen(tracks, favorites, recent, counts, playlist, onPlay={play(it)}, onFavorite={ favorites = if (favorites.contains(it.id)) favorites-it.id else favorites+it.id; saveLists() }, onAdd={playlist=(playlist+it.id).distinct();saveLists()})
                "Folders" -> FolderScreen(tracks, onPlay={play(it)})
                "Lyrics" -> LyricsScreen(current, lyricLines, lyricText, translatedLyrics, position, isTranslating, onSeek={ player.seekTo(it) }, onTranslate={ isTranslating=true; scope.launch { translateLyrics(lyricLines.joinToString("\n") { it.text }.ifBlank { lyricText }) { translatedLyrics=it; isTranslating=false } } }, onSearch={ t,a -> scope.launch { fetchLyrics(Track("manual",t,a,"",0)) { l,p -> lyricLines=l;lyricText=p;translatedLyrics="" } } })
                "Shazam" -> ShazamScreen(shazamHistory, status, identifyBusy, onStart={ if (identifyToken.isBlank()) status="ابتدا کلید AudD را در تنظیمات وارد کن." else if(ContextCompat.checkSelfPermission(context,Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){micPermission.launch(Manifest.permission.RECORD_AUDIO);status="مجوز میکروفون لازم است؛ دوباره تلاش کن."} else { identifyBusy=true; status="در حال ضبط و تشخیص…"; scope.launch { val result = recognizeWithAudD(context, identifyToken); identifyBusy=false; status=result; if(result.startsWith("♫")){ shazamHistory=(listOf(result)+shazamHistory).distinct().take(100); saveLists() } } } })
                "Equalizer" -> EqualizerScreen(audioSessionId)
                "Playlists" -> LibraryScreen(tracks.filter { playlist.contains(it.id) }, favorites, recent, counts, playlist, onPlay={play(it)}, onFavorite={ favorites=favorites+it.id;saveLists() }, onAdd={})
                "Settings" -> SettingsScreen(identifyToken, onTokenChange={ identifyToken=it; prefs.edit().putString("audd_token",it.trim()).apply() })
            }
            Spacer(Modifier.weight(1f))
            if (current != null) MiniPlayer(current!!, isPlaying, onToggle={ if(isPlaying) player.pause() else player.play() }, onOpen={tab="Home"})
            Row(Modifier.fillMaxWidth().padding(top=10.dp,bottom=8.dp), horizontalArrangement=Arrangement.SpaceBetween) {
                listOf("Home" to Icons.Default.Home, "Search" to Icons.Default.Search, "Library" to Icons.Default.LibraryMusic, "Shazam" to Icons.Default.GraphicEq, "More" to Icons.Default.MoreHoriz).forEach { (name, icon) ->
                    val selected = tab==name || (name=="More" && tab in listOf("Folders","Lyrics","Equalizer","Playlists","Settings"))
                    Column(Modifier.clickable { tab= if(name=="More") "Settings" else name }.padding(horizontal=5.dp), horizontalAlignment=Alignment.CenterHorizontally) {
                        Icon(icon,null,tint=if(selected) purple else Color.Gray,modifier=Modifier.size(23.dp)); Text(name, color=if(selected) purple else Color.Gray,fontSize=10.sp)
                    }
                }
            }
        }
    }
}

@Composable private fun HomeScreen(track:Track?,playing:Boolean,pos:Long,dur:Long,lyrics:String,count:Int,onPlay:()->Unit,onNext:()->Unit,onLyrics:()->Unit,onLibrary:()->Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment=Alignment.CenterHorizontally) {
        Spacer(Modifier.height(18.dp)); Box(Modifier.size(240.dp).clip(RoundedCornerShape(34.dp)).background(Brush.linearGradient(listOf(Color(0xFF002A68),Color(0xFF5A0D88),Color(0xFF080B24)))).border(1.dp,purple,RoundedCornerShape(34.dp)), contentAlignment=Alignment.Center) {
            Column(horizontalAlignment=Alignment.CenterHorizontally) { Icon(Icons.Default.Headphones,null,tint=Color.White,modifier=Modifier.size(100.dp)); Icon(Icons.Default.MusicNote,null,tint=Color(0xFFD58BFF),modifier=Modifier.size(54.dp)) }
        }
        Spacer(Modifier.height(18.dp)); Text(track?.title ?: "No song selected",fontSize=22.sp,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis); Text(track?.artist ?: "Choose music from your library",color=Color.LightGray)
        Spacer(Modifier.height(20.dp)); NeonWave()
        Slider(value=if(dur>0) pos.toFloat().coerceIn(0f,dur.toFloat()) else 0f,onValueChange={},valueRange=0f..(dur.coerceAtLeast(1)).toFloat(),colors=SliderDefaults.colors(thumbColor=Color.White,activeTrackColor=purple,inactiveTrackColor=Color.DarkGray))
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text(time(pos),color=Color.Gray,fontSize=12.sp);Text(time(dur),color=Color.Gray,fontSize=12.sp)}
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(25.dp),modifier=Modifier.padding(vertical=12.dp)) {
            Icon(Icons.Default.Shuffle,null,tint=Color.White); Icon(Icons.Default.SkipPrevious,null,tint=Color.White,modifier=Modifier.size(34.dp)); Box(Modifier.size(70.dp).clip(CircleShape).background(Brush.linearGradient(listOf(purple,blue))).clickable { onPlay() },contentAlignment=Alignment.Center){Icon(if(playing) Icons.Default.Pause else Icons.Default.PlayArrow,null,tint=Color.White,modifier=Modifier.size(40.dp))}; Icon(Icons.Default.SkipNext,null,tint=Color.White,modifier=Modifier.size(34.dp).clickable{onNext()});Icon(Icons.Default.Repeat,null,tint=Color.White)
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text("♫  NEON VISUALIZER",color=purple,fontSize=12.sp);Text("$count TRACKS",color=Color.Gray,fontSize=12.sp)}
        Spacer(Modifier.height(12.dp)); Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){ OutlinedButton(onClick=onLyrics){Text("♫  LYRICS")};OutlinedButton(onClick=onLibrary){Text("OPEN LIBRARY")}}
    }
}
@Composable private fun NeonWave(){ Row(Modifier.fillMaxWidth().height(45.dp),horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically){ repeat(35){i-> Box(Modifier.padding(horizontal=2.dp).width(4.dp).height((8+(i*17%34)).dp).clip(CircleShape).background(Brush.verticalGradient(listOf(purple,blue)))) } } }
@Composable private fun OnlineScreen(onPlayUrl:(String)->Unit){
    var url by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        Text("ONLINE MUSIC",fontSize=24.sp,fontWeight=FontWeight.Bold)
        Text("پخش مستقیم لینک صوتی",color=Color.Gray,fontSize=13.sp,modifier=Modifier.padding(top=6.dp,bottom=18.dp))
        OutlinedTextField(value=url,onValueChange={url=it},modifier=Modifier.fillMaxWidth(),label={Text("Audio stream URL")},placeholder={Text("https://example.com/song.mp3")},singleLine=true)
        Button(onClick={ if(url.startsWith("https://") || url.startsWith("http://")) onPlayUrl(url) },enabled=url.startsWith("https://") || url.startsWith("http://"),modifier=Modifier.fillMaxWidth().padding(top=12.dp),colors=ButtonDefaults.buttonColors(containerColor=purple)){Text("PLAY ONLINE")}
        Text("نکته: لینک باید مستقیماً به فایل صوتی یا استریم قابل پخش اشاره کند؛ لینک صفحه وب یا سرویس‌های دارای محدودیت پخش مستقیم کار نمی‌کند.",color=Color.Gray,fontSize=12.sp,modifier=Modifier.padding(top=14.dp))
    }
}

@Composable private fun LibraryScreen(tracks:List<Track>,favorites:Set<String>,recent:List<String>,counts:Map<String,Int>,playlist:List<String>,onPlay:(Track)->Unit,onFavorite:(Track)->Unit,onAdd:(Track)->Unit){
    var filter by remember { mutableStateOf("All songs") }; Column(Modifier.fillMaxSize()) { Text("LIBRARY",fontSize=25.sp,fontWeight=FontWeight.Bold); Row(Modifier.horizontalScroll(rememberScrollState())){listOf("All songs","Recently played","Most played","Favorites","Playlists").forEach{Text(it,Modifier.padding(6.dp).clip(RoundedCornerShape(20.dp)).background(if(filter==it)purple.copy(.25f) else panel).clickable{filter=it}.padding(10.dp),color=if(filter==it)Color.White else Color.Gray,fontSize=12.sp)}}
        val shown=when(filter){"Recently played"->tracks.filter{recent.contains(it.id)}.sortedBy{recent.indexOf(it.id)};"Most played"->tracks.sortedByDescending{counts[it.id]?:0};"Favorites"->tracks.filter{favorites.contains(it.id)};"Playlists"->tracks.filter{playlist.contains(it.id)};else->tracks.sortedBy{it.title.lowercase()} }
        Text("${shown.size} tracks",color=Color.Gray,fontSize=12.sp,modifier=Modifier.padding(8.dp)); LazyColumn { items(shown){t->TrackRow(t,favorites.contains(t.id),{onPlay(t)},{onFavorite(t)},{onAdd(t)})} }
    }
}
@Composable private fun FolderScreen(tracks:List<Track>,onPlay:(Track)->Unit){ val groups=tracks.groupBy{ Uri.parse(it.uri).lastPathSegment?.substringBeforeLast('/')?:"Music" }; LazyColumn { item{Text("FOLDERS",fontSize=24.sp,fontWeight=FontWeight.Bold,modifier=Modifier.padding(8.dp))};groups.forEach{(folder,items)->item{Text("▣  $folder  ·  ${items.size} tracks",color=purple,modifier=Modifier.padding(10.dp))};items.forEach{t->item{TrackRow(t,false,{onPlay(t)},{},{})}}} } }
@Composable private fun TrackRow(t:Track,fav:Boolean,onPlay:()->Unit,onFav:()->Unit,onAdd:()->Unit){Row(Modifier.fillMaxWidth().padding(vertical=5.dp).clip(RoundedCornerShape(14.dp)).background(panel).clickable{onPlay()}.padding(10.dp),verticalAlignment=Alignment.CenterVertically){Box(Modifier.size(42.dp).clip(RoundedCornerShape(10.dp)).background(Brush.linearGradient(listOf(purple,blue))),contentAlignment=Alignment.Center){Icon(Icons.Default.MusicNote,null,tint=Color.White)};Column(Modifier.weight(1f).padding(start=10.dp)){Text(t.title,maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.SemiBold);Text(t.artist,color=Color.Gray,fontSize=12.sp)};IconButton(onClick=onFav){Icon(if(fav)Icons.Default.Favorite else Icons.Default.FavoriteBorder,null,tint=if(fav)purple else Color.Gray)};IconButton(onClick=onAdd){Icon(Icons.Default.Add,null,tint=Color.Gray)}}}
@Composable private fun LyricsScreen(track:Track?,lines:List<LyricLine>,plain:String,translated:String,pos:Long,translating:Boolean,onSeek:(Long)->Unit,onTranslate:()->Unit,onSearch:(String,String)->Unit){
    var title by remember(track?.id){mutableStateOf(track?.title?:"")};var artist by remember(track?.id){mutableStateOf(track?.artist?:"")};var showTranslation by remember{mutableStateOf(true)}
    Column(Modifier.fillMaxSize()) { Text("LYRICS / KARAOKE",fontSize=23.sp,fontWeight=FontWeight.Bold); Row { OutlinedTextField(title,{title=it},Modifier.weight(1f),label={Text("Track")}); Spacer(Modifier.width(6.dp)); OutlinedTextField(artist,{artist=it},Modifier.weight(1f),label={Text("Artist")}) }; Row(verticalAlignment=Alignment.CenterVertically){Button(onClick={onSearch(title,artist)},colors=ButtonDefaults.buttonColors(containerColor=purple)){Text("دریافت متن")}; Spacer(Modifier.width(8.dp)); Button(onClick=onTranslate,enabled=lines.isNotEmpty()||plain.isNotBlank(),colors=ButtonDefaults.buttonColors(containerColor=blue)){Text(if(translating)"در حال ترجمه…" else "ترجمه فارسی")}}; Row(verticalAlignment=Alignment.CenterVertically){Text("نمایش ترجمه",color=Color.LightGray);Switch(showTranslation,{showTranslation=it})}; Spacer(Modifier.height(8.dp)); if(lines.isNotEmpty()) LazyColumn(horizontalAlignment=Alignment.CenterHorizontally){items(lines){line->val active=pos>=line.time && lines.lastOrNull{it.time<=pos}==line;Column(Modifier.fillMaxWidth().clickable{onSeek(line.time)}.padding(vertical=9.dp),horizontalAlignment=Alignment.CenterHorizontally){Text(line.text,color=if(active)Color(0xFFDCA8FF) else Color.LightGray,fontSize=if(active)22.sp else 17.sp,fontWeight=if(active)FontWeight.Bold else FontWeight.Normal);if(showTranslation&&translated.isNotBlank()){val idx=lines.indexOf(line);val tr=translated.split("\n").getOrNull(idx).orEmpty();if(tr.isNotBlank())Text(tr,color=if(active)Color(0xFF72C9FF) else Color.Gray,fontSize=if(active)16.sp else 13.sp)}}}} else Text(plain,color=Color.LightGray,modifier=Modifier.verticalScroll(rememberScrollState())) }
}
@Composable private fun ShazamScreen(history:List<String>,status:String,busy:Boolean,onStart:()->Unit){Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),horizontalAlignment=Alignment.CenterHorizontally){Text("NEON IDENTIFY",fontSize=24.sp,fontWeight=FontWeight.Bold);Spacer(Modifier.height(40.dp));Box(Modifier.size(170.dp).clip(CircleShape).background(Brush.radialGradient(listOf(purple,Color(0xFF211044),bg))).border(2.dp,purple,CircleShape).clickable(enabled=!busy){onStart()},contentAlignment=Alignment.Center){if(busy) CircularProgressIndicator(color=Color.White) else Icon(Icons.Default.GraphicEq,null,tint=Color.White,modifier=Modifier.size(85.dp))};Text("برای شناسایی، دکمه را بزن و ۸ ثانیه صبر کن",modifier=Modifier.padding(20.dp));Text(status,color=Color.Gray,fontSize=12.sp);Text("IDENTIFICATION HISTORY",modifier=Modifier.align(Alignment.Start).padding(top=25.dp),color=purple,fontWeight=FontWeight.Bold);history.forEach{Text(it,Modifier.fillMaxWidth().padding(10.dp).background(panel,RoundedCornerShape(10.dp)).padding(12.dp))}} }
@Composable private fun EqualizerScreen(audioSessionId:Int){
    var enabled by remember{mutableStateOf(true)}; var preset by remember{mutableStateOf("Normal")}; var bass by remember{mutableFloatStateOf(0f)}; var reverb by remember{mutableIntStateOf(0)}; val bands= remember(audioSessionId){ mutableStateListOf(0f,0f,0f,0f,0f) }; var error by remember{mutableStateOf("")}
    val eq= remember(audioSessionId){ try { if(audioSessionId>0) Equalizer(0,audioSessionId).apply{enabled=true} else null } catch(e:Exception){error=e.message?:"Equalizer unavailable";null} }
    val bb= remember(audioSessionId){ try { if(audioSessionId>0) BassBoost(0,audioSessionId) else null }catch(_:Exception){null} }
    DisposableEffect(eq,bb){onDispose{try{eq?.release();bb?.release()}catch(_:Exception){}}}
    LaunchedEffect(eq){if(eq!=null){val n=eq.numberOfBands.toInt().coerceAtMost(5);for(i in 0 until n){val range=eq.bandLevelRange;bands[i]=0f}}}
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())){Row(verticalAlignment=Alignment.CenterVertically){Text("EQUALIZER",fontSize=24.sp,fontWeight=FontWeight.Bold);Spacer(Modifier.weight(1f));Switch(enabled,{enabled=it;eq?.enabled=it;bb?.enabled=it})};Row(Modifier.horizontalScroll(rememberScrollState())){listOf("Normal","Rock","Pop","Jazz","Classical").forEach{Text(it,Modifier.padding(5.dp).clip(RoundedCornerShape(16.dp)).background(if(preset==it)purple else panel).clickable{preset=it;try{val idx=listOf("Normal","Rock","Pop","Jazz","Classical").indexOf(it);if(eq!=null&&idx<eq.numberOfPresets.toInt())eq.usePreset(idx.toShort())}catch(_:Exception) {}}.padding(12.dp))}};Text(if(eq==null)"افکت صوتی روی این دستگاه در دسترس نیست" else "تنظیم مستقیم صدای خروجی",color=Color.Gray,fontSize=12.sp);Row(Modifier.fillMaxWidth().height(240.dp),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically){val n=eq?.numberOfBands?.toInt()?.coerceAtMost(5)?:5;for(i in 0 until n){val label=try{eq?.getCenterFreq(i.toShort())?.div(1000)?.let{"${it}k"}?:"${i+1}"}catch(_:Exception){"${i+1}"};val range=eq?.bandLevelRange;val min=(range?.get(0)?:-1500).toFloat();val max=(range?.get(1)?:1500).toFloat();var v by remember(audioSessionId,i){mutableFloatStateOf(0f)};Column(horizontalAlignment=Alignment.CenterHorizontally){Slider(value=v,onValueChange={v=it;try{eq?.setBandLevel(i.toShort(),it.toInt().coerceIn(min.toInt(),max.toInt()).toShort())}catch(_:Exception){}},valueRange=min..max,modifier=Modifier.height(190.dp).width(42.dp),enabled=enabled&&eq!=null);Text(label,fontSize=10.sp,color=Color.Gray)}}};Text("Bass Boost",color=Color.White);Slider(bass,{bass=it;try{bb?.setStrength((it*1000).toInt().toShort())}catch(_:Exception){}},enabled=enabled&&bb!=null);Text("Reverb",color=Color.White);Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){listOf("خاموش","اتاق کوچک","اتاق متوسط","سالن").forEachIndexed{i,v->Text(v,Modifier.clip(RoundedCornerShape(12.dp)).background(if(reverb==i)purple else panel).clickable{reverb=i}.padding(8.dp),fontSize=11.sp)}};if(error.isNotBlank())Text(error,color=Color.Gray,fontSize=11.sp)}
}
@Composable private fun SettingsScreen(token:String,onTokenChange:(String)->Unit){Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())){Text("SETTINGS",fontSize=24.sp,fontWeight=FontWeight.Bold);Text("AudD API token (required for song recognition)",color=purple,modifier=Modifier.padding(top=16.dp));var key by remember(token){mutableStateOf(token)};OutlinedTextField(value=key,onValueChange={key=it;onTokenChange(it)},modifier=Modifier.fillMaxWidth(),label={Text("Paste AudD token")},singleLine=true);Text("Create a free token at dashboard.audd.io. Keep it private.",color=Color.Gray,fontSize=11.sp);listOf("Dark neon theme","Gapless playback","Auto play","Sleep timer","Audio focus","About NEON MUSIC").forEach{var on by remember{mutableStateOf(true)};Row(Modifier.fillMaxWidth().padding(vertical=8.dp).background(panel,RoundedCornerShape(12.dp)).padding(12.dp),verticalAlignment=Alignment.CenterVertically){Text(it,Modifier.weight(1f));Switch(on,{on=it})}}} }
@Composable private fun MiniPlayer(t:Track,playing:Boolean,onToggle:()->Unit,onOpen:()->Unit){Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(Color(0xFF171329)).clickable{onOpen()}.padding(10.dp),verticalAlignment=Alignment.CenterVertically){Icon(Icons.Default.Album,null,tint=purple,modifier=Modifier.size(34.dp));Column(Modifier.weight(1f).padding(start=8.dp)){Text(t.title,maxLines=1);Text(t.artist,color=Color.Gray,fontSize=11.sp)};IconButton(onClick=onToggle){Icon(if(playing)Icons.Default.Pause else Icons.Default.PlayArrow,null,tint=Color.White)}}}

private fun writeLeInt(out: DataOutputStream, value: Int) {
    out.writeByte(value and 0xff)
    out.writeByte((value ushr 8) and 0xff)
    out.writeByte((value ushr 16) and 0xff)
    out.writeByte((value ushr 24) and 0xff)
}

private fun writeLeShort(out: DataOutputStream, value: Int) {
    out.writeByte(value and 0xff)
    out.writeByte((value ushr 8) and 0xff)
}

private suspend fun recognizeWithAudD(context:Context, token:String):String = withContext(Dispatchers.IO) {
    val sampleRate=44100; val seconds=8; val minBuffer=AudioRecord.getMinBufferSize(sampleRate,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4096)
    val recorder=AudioRecord(MediaRecorder.AudioSource.MIC,sampleRate,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,minBuffer*2)
    try {
        if(recorder.state!=AudioRecord.STATE_INITIALIZED) return@withContext "ضبط صدا روی این دستگاه در دسترس نیست."
        val pcm=ByteArrayOutputStream(); val buf=ByteArray(minBuffer); recorder.startRecording(); val end=System.currentTimeMillis()+seconds*1000L
        while(System.currentTimeMillis()<end){val n=recorder.read(buf,0,buf.size);if(n>0)pcm.write(buf,0,n)}
        recorder.stop(); val raw=pcm.toByteArray(); val wav=ByteArrayOutputStream(); val out=DataOutputStream(wav); val dataSize=raw.size
        out.writeBytes("RIFF"); writeLeInt(out, 36 + dataSize); out.writeBytes("WAVEfmt "); writeLeInt(out, 16); writeLeShort(out, 1); writeLeShort(out, 1); writeLeInt(out, sampleRate); writeLeInt(out, sampleRate * 2); writeLeShort(out, 2); writeLeShort(out, 16); out.writeBytes("data"); writeLeInt(out, dataSize); out.write(raw); out.flush()
        val body=MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("api_token",token).addFormDataPart("return","apple_music,spotify").addFormDataPart("file","neon-capture.wav",wav.toByteArray().toRequestBody("audio/wav".toMediaType())).build()
        val response=OkHttpClient().newCall(Request.Builder().url("https://api.audd.io/").post(body).build()).execute(); val json=JSONObject(response.body?.string().orEmpty()); val result=json.optJSONObject("result")
        if(json.optString("status")!="success" || result==null) "آهنگی شناسایی نشد؛ دوباره در محیط کم‌صداتر امتحان کن." else "♫ ${result.optString("title")} — ${result.optString("artist")}"
    } catch(e:Exception){"خطا در تشخیص: ${e.localizedMessage}"} finally {try{recorder.release()}catch(_:Exception){}}
}

private fun scanAudio(context:Context):List<Track>{val list=mutableListOf<Track>();val projection=arrayOf(MediaStore.Audio.Media._ID,MediaStore.Audio.Media.TITLE,MediaStore.Audio.Media.ARTIST,MediaStore.Audio.Media.DURATION);val c:Cursor?=context.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,projection,"${MediaStore.Audio.Media.IS_MUSIC} != 0",null,"${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC");c?.use{while(it.moveToNext()){val id=it.getLong(0);list.add(Track(id.toString(),it.getString(1)?:"Unknown",it.getString(2)?:"Unknown",ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,id).toString(),it.getLong(3)))}};return list}
private suspend fun fetchLyrics(track:Track,done:(List<LyricLine>,String)->Unit){withContext(Dispatchers.IO){try{val q="https://lrclib.net/api/search?track_name=${URLEncoder.encode(track.title,"UTF-8")}&artist_name=${URLEncoder.encode(track.artist,"UTF-8")}";val req=Request.Builder().url(q).header("User-Agent","NEON-MUSIC/1.0 (Android)").build();val response=OkHttpClient().newCall(req).execute();val arr=JSONArray(response.body?.string().orEmpty());if(arr.length()>0){val obj=arr.getJSONObject(0);val synced=obj.optString("syncedLyrics");val plain=obj.optString("plainLyrics","متن آهنگ پیدا نشد");val lines=Regex("\\[(\\d{2}):(\\d{2})(?:\\.(\\d{2,3}))?]([^\\r\\n]*)").findAll(synced).map{m->val ms=m.groupValues[3].padEnd(3,'0').take(3).toLongOrNull()?:0;LyricLine((m.groupValues[1].toLong()*60+m.groupValues[2].toLong())*1000+ms,m.groupValues[4].trim())}.toList();withContext(Dispatchers.Main){done(lines,plain)}}else withContext(Dispatchers.Main){done(emptyList(),"متنی برای این آهنگ پیدا نشد.")}}catch(e:Exception){withContext(Dispatchers.Main){done(emptyList(),"خطا در دریافت لیریک: ${e.message}")}}}}
private fun time(ms:Long):String{val s=(ms/1000).coerceAtLeast(0);return "%02d:%02d".format(s/60,s%60)}

private suspend fun translateLyrics(text:String,done:(String)->Unit){withContext(Dispatchers.IO){try{val chunks=text.lines().filter{it.isNotBlank()};val translated=chunks.map{line->val q=URLEncoder.encode(line,"UTF-8");val url="https://api.mymemory.translated.net/get?q=$q&langpair=en|fa";val response=OkHttpClient().newCall(Request.Builder().url(url).build()).execute();JSONObject(response.body?.string().orEmpty()).optJSONObject("responseData")?.optString("translatedText").orEmpty().ifBlank{line}};withContext(Dispatchers.Main){done(translated.joinToString("\n"))}}catch(e:Exception){withContext(Dispatchers.Main){done("ترجمه در دسترس نیست: ${e.message}")}}}}
