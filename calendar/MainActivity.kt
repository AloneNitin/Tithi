package `in`.tithi.calendar

import android.os.Bundle
import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.ContentValues
import android.provider.CalendarContract
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.text.ParseException

private val Accent = Color(0xFF3478F6)
private val Soft = Color(0xFFF3F6FB)
private val Ink = Color(0xFF20242B)
internal data class Event(val id:Long,val title:String,val date:String,val start:String,val end:String,val place:String,val notes:String,val group:String,val alert:String,val repeat:String="Never",val allDay:Boolean=false,val reminders:String="10 minutes before",val color:String="Blue")
data class Task(val id:Long,val title:String,val done:Boolean=false,val dueDate:String="",val priority:String="Normal",val category:String="Personal")

class MainActivity : ComponentActivity() {
 override fun onCreate(savedInstanceState:Bundle?) { super.onCreate(savedInstanceState)
  val prefs=getSharedPreferences("tithi", MODE_PRIVATE)
  createCalanderNotificationChannel(this)
  if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) {
   requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 401)
  }
  setContent {
   var events by remember { mutableStateOf(readEvents(prefs.getString("events","[]")!!)) }
   LaunchedEffect(events) { scheduleCalanderReminders(this@MainActivity, events) }
   var tasks by remember { mutableStateOf(readTasks(prefs.getString("tasks","[]")!!)) }
   var dark by remember { mutableStateOf(prefs.getBoolean("dark",false)) }
   var syncStatus by remember { mutableStateOf("Not synced yet") }
   var taskInput by remember { mutableStateOf("") }
   var selected by remember { mutableStateOf(today()) }
   var month by remember { mutableIntStateOf(Calendar.getInstance().get(Calendar.MONTH)) }
   var year by remember { mutableIntStateOf(Calendar.getInstance().get(Calendar.YEAR)) }
   var view by remember { mutableStateOf("Month") }
   var editor by remember { mutableStateOf(false) }
   var editing by remember { mutableStateOf<Event?>(null) }
   var search by remember { mutableStateOf(false) }
   var query by remember { mutableStateOf("") }
   var tab by remember { mutableStateOf("Calendar") }
   fun save(list:List<Event>) { events=list; prefs.edit().putString("events",writeEvents(list)).apply() }
   fun saveTasks(list:List<Task>) { tasks=list; prefs.edit().putString("tasks",writeTasks(list)).apply() }
   var backupStatus by remember { mutableStateOf("Backup is stored as a JSON file.") }
   val exportBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
    if(uri!=null) {
     try {
      val payload=JSONObject().put("format","CalanderBackup").put("version",1).put("events",JSONArray(writeEvents(events))).put("tasks",JSONArray(writeTasks(tasks))).toString(2)
      contentResolver.openOutputStream(uri)?.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
      backupStatus="Backup exported successfully."
     } catch(e:Exception) { backupStatus="Backup export failed: ${e.message}" }
    }
   }
   val importBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if(uri!=null) {
     try {
      val payload=contentResolver.openInputStream(uri)?.bufferedReader()?.use{it.readText()} ?: throw IllegalStateException("Cannot read selected file")
      val root=JSONObject(payload)
      if(root.optString("format")!="CalanderBackup") throw IllegalArgumentException("This is not a Calander backup file")
      val restoredEvents=readEvents(root.getJSONArray("events").toString())
      val restoredTasks=readTasks(root.optJSONArray("tasks")?.toString() ?: "[]")
      save(restoredEvents)
      saveTasks(restoredTasks)
      backupStatus="Restore complete: ${restoredEvents.size} events and ${restoredTasks.size} tasks."
     } catch(e:Exception) { backupStatus="Restore failed: ${e.message}" }
    }
   }
   MaterialTheme(colorScheme=if(dark) darkColorScheme(primary=Color(0xFF8AB4FF),background=Color(0xFF101522),surface=Color(0xFF182131),onSurface=Color(0xFFEAF0FA)) else lightColorScheme(primary=Accent,background=Color(0xFFF5F7FC),surface=Color.White,onSurface=Ink)) {
    Scaffold(containerColor=MaterialTheme.colorScheme.background,bottomBar={
     NavigationBar(containerColor=MaterialTheme.colorScheme.surface,tonalElevation=8.dp) {
      listOf("Calendar","Search","Tasks","Settings").forEach { t ->
       NavigationBarItem(selected=tab==t,onClick={tab=t;if(t=="Search")search=true},icon={
        Icon(when(t){"Calendar"->Icons.Default.CalendarMonth;"Search"->Icons.Default.Search;"Tasks"->Icons.Default.TaskAlt;else->Icons.Default.Settings},null)
       },label={Text(t)},colors=NavigationBarItemDefaults.colors(selectedIconColor=Accent,selectedTextColor=Accent,indicatorColor=Accent.copy(alpha=.12f)))
      }
     }
    },floatingActionButton={FloatingActionButton(onClick={editing=null;editor=true},containerColor=Accent,contentColor=Color.White){Icon(Icons.Default.Add,"New event")}}) { pad ->
     Column(Modifier.fillMaxSize().padding(pad)) {
      if(tab=="Calendar" || tab=="Search") {
       Row(Modifier.fillMaxWidth().padding(start=20.dp,end=10.dp,top=18.dp,bottom=12.dp),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text("YOUR SCHEDULE",color=Accent,fontWeight=FontWeight.Bold,style=MaterialTheme.typography.labelMedium,letterSpacing=1.3.sp);Text(if(view=="Year") year.toString() else monthName(month)+" "+year,style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold) }
        IconButton(onClick={search=true;tab="Search"}){Icon(Icons.Default.Search,"Search")}
        IconButton(onClick={selected=today();month=Calendar.getInstance().get(Calendar.MONTH);year=Calendar.getInstance().get(Calendar.YEAR)}){Icon(Icons.Default.Today,"Today")}
        IconButton(onClick={val c=Calendar.getInstance();c.set(year,month,1);c.add(Calendar.MONTH,-1);year=c.get(Calendar.YEAR);month=c.get(Calendar.MONTH)}){Icon(Icons.Default.ChevronLeft,"Previous month")}
        IconButton(onClick={val c=Calendar.getInstance();c.set(year,month,1);c.add(Calendar.MONTH,1);year=c.get(Calendar.YEAR);month=c.get(Calendar.MONTH)}){Icon(Icons.Default.ChevronRight,"Next month")}
       }
       Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=14.dp),horizontalArrangement=Arrangement.spacedBy(7.dp)) {
        listOf("Day","Week","Month","Year","Schedule").forEach { v -> FilterChip(selected=view==v,onClick={view=v},label={Text(v)},shape=RoundedCornerShape(12.dp),colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Accent,selectedLabelColor=Color.White)) }
       }
       when(view) {
        "Month" -> MonthView(year,month,selected,events){selected=it}
        "Year" -> YearView(year,month){selected=it;val c=parseCal(it);month=c.get(Calendar.MONTH);view="Month"}
        "Week" -> WeekView(selected,events){selected=it}
        "Day" -> DayView(selected,events)
        else -> Unit
       }
       if(view=="Month"||view=="Week"||view=="Day") {
        Divider(color=Color(0xFFE9ECF1))
        Row(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=14.dp),verticalAlignment=Alignment.CenterVertically) {
         Text(formatDate(selected),fontWeight=FontWeight.Bold,style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f))
         Text("Today",color=Accent,modifier=Modifier.clickable{selected=today()})
        }
        val daily=events.filter{occursOnDate(it,selected)}.sortedBy{it.start}
        if(daily.isEmpty()) Box(Modifier.fillMaxWidth().weight(1f),contentAlignment=Alignment.Center) { Column(horizontalAlignment=Alignment.CenterHorizontally){Icon(Icons.Default.EventAvailable,null,tint=Color.LightGray,modifier=Modifier.size(38.dp));Text("No events",color=Color.Gray,modifier=Modifier.padding(8.dp))} }
        else LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(horizontal=16.dp)){items(daily,key={it.id}){e->EventCard(e){editing=e;editor=true}}}
       } else if(view=="Schedule") {
        val ordered=events.sortedBy{it.date+it.start}
        if(ordered.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){Text("No upcoming events",color=Color.Gray)}
        else LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(16.dp)){items(ordered,key={it.id}){e->EventCard(e){editing=e;editor=true}}}
       } else if(view=="Year") { Spacer(Modifier.weight(1f)) }
      }
      if(tab=="Tasks") {
       var taskFilter by remember{mutableStateOf("All")}
       var taskQuery by remember{mutableStateOf("")}
       var taskPriority by remember{mutableStateOf("Normal")}
       var taskDue by remember{mutableStateOf("")}
       var editTask by remember{mutableStateOf<Task?>(null)}
       var editTitle by remember{mutableStateOf("")}
       var editDue by remember{mutableStateOf("")}
       var editPriority by remember{mutableStateOf("Normal")}
       val completed=tasks.count{it.done}
       Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal=20.dp,vertical=18.dp)){Text("STAY ON TRACK",color=Accent,fontWeight=FontWeight.Bold,style=MaterialTheme.typography.labelMedium,letterSpacing=1.2.sp);Text("My tasks",style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold);Text("${tasks.size-completed} remaining · ${completed} completed",color=Color.Gray,style=MaterialTheme.typography.bodySmall)}
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
         Card(Modifier.weight(1f),colors=CardDefaults.cardColors(containerColor=Accent.copy(alpha=.10f)),shape=RoundedCornerShape(16.dp)){Column(Modifier.padding(14.dp)){Icon(Icons.Default.PendingActions,null,tint=Accent);Text("${tasks.size-completed}",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold);Text("To do",color=Color.Gray,style=MaterialTheme.typography.labelSmall)}}
         Card(Modifier.weight(1f),colors=CardDefaults.cardColors(containerColor=Color(0xFF24A477).copy(alpha=.10f)),shape=RoundedCornerShape(16.dp)){Column(Modifier.padding(14.dp)){Icon(Icons.Default.TaskAlt,null,tint=Color(0xFF24A477));Text("${completed}",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold);Text("Completed",color=Color.Gray,style=MaterialTheme.typography.labelSmall)}}
        }
        OutlinedTextField(taskQuery,{taskQuery=it},Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=10.dp),placeholder={Text("Search tasks…")},leadingIcon={Icon(Icons.Default.Search,null)},singleLine=true,shape=RoundedCornerShape(14.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=16.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){listOf("All","Active","Completed").forEach{f->FilterChip(selected=taskFilter==f,onClick={taskFilter=f},label={Text(f)})}}
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){OutlinedTextField(taskInput,{taskInput=it},Modifier.weight(1f),placeholder={Text("Add a new task…")},singleLine=true,shape=RoundedCornerShape(14.dp),leadingIcon={Icon(Icons.Default.AddTask,null)});Spacer(Modifier.width(8.dp));FilledIconButton(onClick={if(taskInput.isNotBlank()){saveTasks(tasks+Task(System.currentTimeMillis(),taskInput.trim(),false,taskDue,taskPriority));taskInput="";taskDue="";taskPriority="Normal"}},enabled=taskInput.isNotBlank(),modifier=Modifier.size(52.dp)){Icon(Icons.Default.Add,"Add task")}}
        if(taskInput.isNotBlank()) {
         OutlinedTextField(taskDue,{taskDue=it},Modifier.fillMaxWidth().padding(horizontal=16.dp),label={Text("Due date YYYY-MM-DD (optional)")},singleLine=true,shape=RoundedCornerShape(12.dp))
         Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=16.dp,vertical=6.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){listOf("Low","Normal","High","Urgent").forEach{p->FilterChip(selected=taskPriority==p,onClick={taskPriority=p},label={Text(p)})}}
        }
        val visibleTasks=tasks.filter{(taskFilter=="All"||(taskFilter=="Active"&&!it.done)||(taskFilter=="Completed"&&it.done))&&(taskQuery.isBlank()||it.title.contains(taskQuery,true)||it.category.contains(taskQuery,true))}.sortedWith(compareBy<Task>{it.done}.thenByDescending{when(it.priority){"Urgent"->4;"High"->3;"Normal"->2;else->1}}.thenBy{it.dueDate})
        if(visibleTasks.isEmpty()) Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){Column(horizontalAlignment=Alignment.CenterHorizontally){Icon(Icons.Default.Checklist,null,tint=Color.LightGray,modifier=Modifier.size(44.dp));Text("You're all caught up",fontWeight=FontWeight.SemiBold,modifier=Modifier.padding(top=8.dp));Text("Add a task above to get started.",color=Color.Gray,style=MaterialTheme.typography.bodySmall)}}
        else LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(horizontal=16.dp,vertical=8.dp)){items(visibleTasks,key={it.id}){t->Card(Modifier.fillMaxWidth().padding(vertical=5.dp),shape=RoundedCornerShape(16.dp),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface),elevation=CardDefaults.cardElevation(defaultElevation=1.dp)){Row(Modifier.fillMaxWidth().padding(horizontal=10.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){Checkbox(checked=t.done,onCheckedChange={v->saveTasks(tasks.map{if(it.id==t.id)it.copy(done=v)else it})});Column(Modifier.weight(1f).padding(start=4.dp)){Text(t.title,fontWeight=FontWeight.SemiBold,color=if(t.done)Color.Gray else MaterialTheme.colorScheme.onSurface);Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){Text(t.priority,color=when(t.priority){"Urgent","High"->Color(0xFFE05A4F);"Low"->Color(0xFF27966F);else->Accent},style=MaterialTheme.typography.labelSmall);if(t.dueDate.isNotBlank())Text("Due "+t.dueDate,color=Color.Gray,style=MaterialTheme.typography.labelSmall)}};Row { IconButton(onClick={editTask=t;editTitle=t.title;editDue=t.dueDate;editPriority=t.priority}){Icon(Icons.Default.Edit,"Edit task",tint=Accent)};IconButton(onClick={saveTasks(tasks.filterNot{it.id==t.id})}){Icon(Icons.Default.DeleteOutline,"Delete task",tint=Color.Gray)} }}}}}
       }
       if(editTask!=null) AlertDialog(onDismissRequest={editTask=null},shape=RoundedCornerShape(22.dp),title={Text("Edit task",fontWeight=FontWeight.Bold)},text={
        Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
         OutlinedTextField(editTitle,{editTitle=it},label={Text("Task name")},singleLine=true)
         OutlinedTextField(editDue,{editDue=it},label={Text("Due date YYYY-MM-DD")},singleLine=true)
         Text("Priority",fontWeight=FontWeight.SemiBold)
         Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){listOf("Low","Normal","High","Urgent").forEach{p->FilterChip(selected=editPriority==p,onClick={editPriority=p},label={Text(p)})}}
        }
       },confirmButton={TextButton(onClick={val old=editTask;if(old!=null&&editTitle.isNotBlank())saveTasks(tasks.map{if(it.id==old.id)it.copy(title=editTitle.trim(),dueDate=editDue.trim(),priority=editPriority)else it});editTask=null}){Text("Save")}},dismissButton={TextButton(onClick={editTask=null}){Text("Cancel")}})
      }
      if(tab=="Settings") {
        Column(Modifier.padding(24.dp)) {
         Text("Settings",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
         Text("Calander · Offline calendar",color=Color.Gray)
         Row(verticalAlignment=Alignment.CenterVertically) {
          Text("Dark theme",Modifier.weight(1f))
          Switch(checked=dark,onCheckedChange={dark=it;prefs.edit().putBoolean("dark",it).apply()})
         }
         Text("Events and tasks are stored on this device.",modifier=Modifier.padding(top=12.dp))
         Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
          OutlinedButton(onClick={exportBackup.launch("Calander-backup.json")},modifier=Modifier.weight(1f)){Text("Export backup")}
          OutlinedButton(onClick={importBackup.launch(arrayOf("application/json","text/json"))},modifier=Modifier.weight(1f)){Text("Restore backup")}
         }
         Text(backupStatus,color=Color.Gray,style=MaterialTheme.typography.bodySmall)
         OutlinedButton(onClick={
          val y=Calendar.getInstance().get(Calendar.YEAR)
          val holidays=listOf(
           Event(-1001L,"Republic Day",key(y,0,26),"00:00","23:59","","National holiday","Holiday","1 day before","Yearly",true,"","Blue"),
           Event(-1002L,"Independence Day",key(y,7,15),"00:00","23:59","","National holiday","Holiday","1 day before","Yearly",true,"","Red"),
           Event(-1003L,"Gandhi Jayanti",key(y,9,2),"00:00","23:59","","National holiday","Holiday","1 day before","Yearly",true,"","Green")
          )
          val additions=holidays.filterNot{h->events.any{it.title==h.title && it.group=="Holiday"}}
          save(events+additions)
          backupStatus=if(additions.isEmpty()) "National holidays are already in your calendar." else "Added 3 recurring Indian national holidays."
         },modifier=Modifier.fillMaxWidth()){Text("Add Indian national holidays")}
         Text("Sync with Google and device calendars configured on this phone.",color=Color.Gray)
         Text(syncStatus,color=Color.Gray)
         Button(onClick={
          if(checkSelfPermission(Manifest.permission.READ_CALENDAR)!=PackageManager.PERMISSION_GRANTED || checkSelfPermission(Manifest.permission.WRITE_CALENDAR)!=PackageManager.PERMISSION_GRANTED) {
           requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR,Manifest.permission.WRITE_CALENDAR),402)
           syncStatus="Allow calendar access, then tap Sync now again."
          } else { syncStatus=syncCalendarProvider(this@MainActivity,events); events=readEvents(prefs.getString("events","[]") ?: "[]") }
         },modifier=Modifier.fillMaxWidth()){Text("Sync now")}
        }
       }
     }
    }
    if(editor) EventDialog(editing,selected,{editor=false},{e->save(if(editing==null)events+e else events.map{if(it.id==e.id)e else it});selected=e.date;val c=parseCal(e.date);month=c.get(Calendar.MONTH);year=c.get(Calendar.YEAR);editor=false},{id->save(events.filterNot{it.id==id});editor=false})
    if(search) AlertDialog(onDismissRequest={search=false},shape=RoundedCornerShape(24.dp),title={Text("Search your calendar",fontWeight=FontWeight.Bold)},text={
     Column { OutlinedTextField(query,{query=it},label={Text("Search events, places, categories or notes")},leadingIcon={Icon(Icons.Default.Search,null)},singleLine=true,shape=RoundedCornerShape(14.dp));LazyColumn(Modifier.heightIn(max=320.dp)){items(events.filter{query.isBlank()||it.title.contains(query,true)||it.place.contains(query,true)||it.notes.contains(query,true)}){e->EventCard(e){search=false;selected=e.date;editing=e;editor=true}}} }
    },confirmButton={TextButton(onClick={search=false}){Text("Done")}})
   }
  }
 }
}

@Composable private fun MonthView(y:Int,m:Int,selected:String,events:List<Event>,pick:(String)->Unit) {
 val cal=Calendar.getInstance().apply{set(y,m,1)}
 val offset=(cal.get(Calendar.DAY_OF_WEEK)+5)%7
 val total=cal.getActualMaximum(Calendar.DAY_OF_MONTH)
 Column(Modifier.padding(horizontal=12.dp,vertical=8.dp)) {
  Row(Modifier.fillMaxWidth()){listOf("M","T","W","T","F","S","S").forEach{Text(it,Modifier.weight(1f),color=Color.Gray,style=MaterialTheme.typography.labelMedium,textAlign=androidx.compose.ui.text.style.TextAlign.Center)}}
  for(r in 0..5) Row(Modifier.fillMaxWidth()){for(c in 0..6){
   val n=r*7+c-offset+1
   Box(Modifier.weight(1f).height(48.dp).clickable(enabled=n in 1..total){pick(key(y,m,n))},contentAlignment=Alignment.Center){
    if(n in 1..total){val k=key(y,m,n);Column(horizontalAlignment=Alignment.CenterHorizontally){Box(Modifier.size(31.dp).background(if(k==selected)Accent else Color.Transparent,CircleShape),contentAlignment=Alignment.Center){Text(n.toString(),color=if(k==selected)Color.White else Ink,fontWeight=if(k==selected)FontWeight.Bold else FontWeight.Normal)};if(events.any{occursOnDate(it,k)})Box(Modifier.size(4.dp).background(if(k==selected)Accent else Color(0xFF39A879),CircleShape))}}
   }
  }}
 }
}
@Composable private fun DayView(day:String,events:List<Event>) {
 val daily=events.filter{occursOnDate(it,day)}.sortedBy{it.start}
 Column(Modifier.fillMaxWidth().padding(horizontal=16.dp, vertical=8.dp)) {
  Text("DAY TIMELINE",color=Accent,fontWeight=FontWeight.Bold,style=MaterialTheme.typography.labelSmall)
  if(daily.isEmpty()) Text("Your day is clear. Tap + to add an event.",color=Color.Gray,modifier=Modifier.padding(vertical=14.dp))
  else daily.forEach { event ->
   Row(Modifier.fillMaxWidth().padding(vertical=5.dp),verticalAlignment=Alignment.Top) {
    Text(if(event.allDay) "All day" else event.start,modifier=Modifier.width(66.dp),color=Color.Gray,style=MaterialTheme.typography.labelMedium)
    Column(Modifier.weight(1f).background(Accent.copy(alpha=.09f),RoundedCornerShape(10.dp)).padding(10.dp)) {
     Text(event.title,fontWeight=FontWeight.SemiBold,color=Ink)
     if(!event.allDay) Text("Until ${event.end}",color=Color.Gray,style=MaterialTheme.typography.bodySmall)
     if(event.place.isNotBlank()) Text(event.place,color=Color.Gray,style=MaterialTheme.typography.bodySmall)
    }
   }
  }
 }
}
@Composable private fun YearView(y:Int,m:Int,pick:(String)->Unit) {
 Column(Modifier.fillMaxWidth().padding(16.dp)){(0..11).chunked(3).forEach{row->Row(Modifier.fillMaxWidth()){row.forEach{mo->Column(Modifier.weight(1f).clickable{pick(key(y,mo,1))}.padding(8.dp)){Text(monthName(mo),color=Accent,fontWeight=FontWeight.Bold);Text("M  T  W  T  F  S  S",color=Color.Gray,style=MaterialTheme.typography.labelSmall);Text("1  2  3  4  5  6  7",style=MaterialTheme.typography.labelSmall);Text("8  9 10 11 12 13 14",style=MaterialTheme.typography.labelSmall)}}}}}
}
@Composable private fun WeekView(day:String,events:List<Event>,pick:(String)->Unit) {
 val base=parseCal(day);base.set(Calendar.DAY_OF_WEEK,Calendar.MONDAY)
 Row(Modifier.fillMaxWidth().padding(8.dp)){(0..6).forEach{i->val c=base.clone() as Calendar;c.add(Calendar.DAY_OF_MONTH,i);val k=key(c.get(Calendar.YEAR),c.get(Calendar.MONTH),c.get(Calendar.DAY_OF_MONTH));Column(Modifier.weight(1f).clickable{pick(k)},horizontalAlignment=Alignment.CenterHorizontally){Text(listOf("M","T","W","T","F","S","S")[i],color=Color.Gray);Text(c.get(Calendar.DAY_OF_MONTH).toString(),color=if(k==day)Accent else Ink,fontWeight=FontWeight.Bold);Text(if(events.any{occursOnDate(it,k)})"•" else " ",color=Accent)}}}
}
@Composable private fun EventCard(e:Event,click:()->Unit) {
 Row(Modifier.fillMaxWidth().padding(vertical=6.dp).background(Soft,RoundedCornerShape(13.dp)).clickable{click()}.padding(13.dp),verticalAlignment=Alignment.CenterVertically){
  Box(Modifier.width(4.dp).height(44.dp).background(Accent,RoundedCornerShape(3.dp)))
  Column(Modifier.weight(1f).padding(start=12.dp)){Text(e.title,fontWeight=FontWeight.SemiBold);Text((if(e.allDay)"All day" else e.start+" – "+e.end)+" · "+e.group+(if(e.repeat!="Never")" · "+e.repeat else ""),color=Color.Gray,style=MaterialTheme.typography.bodySmall);if(e.place.isNotBlank())Text(e.place,color=Color.Gray,style=MaterialTheme.typography.bodySmall)}
  if(e.alert!="None")Icon(Icons.Default.NotificationsNone,null,tint=Color.Gray)
 }
}
@Composable private fun EventDialog(old:Event?,day:String,close:()->Unit,save:(Event)->Unit,delete:(Long)->Unit) {
 var title by remember{mutableStateOf(old?.title?:"")};var date by remember{mutableStateOf(old?.date?:day)}
 var start by remember{mutableStateOf(old?.start?:"09:00")};var end by remember{mutableStateOf(old?.end?:"10:00")}
 var place by remember{mutableStateOf(old?.place?:"")};var notes by remember{mutableStateOf(old?.notes?:"")}
 var group by remember{mutableStateOf(old?.group?:"Personal")};var alert by remember{mutableStateOf(old?.alert?:"10 minutes before")}
 var repeat by remember{mutableStateOf(old?.repeat?:"Never")};var allDay by remember{mutableStateOf(old?.allDay?:false)}
 var reminders by remember{mutableStateOf(old?.reminders?:"10 minutes before")};var color by remember{mutableStateOf(old?.color?:"Blue")}
 AlertDialog(onDismissRequest=close,title={Text(if(old==null)"New Event" else "Edit Event")},text={
  Column(Modifier.heightIn(max=540.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
   OutlinedTextField(title,{title=it},label={Text("Title")},singleLine=true)
   OutlinedTextField(date,{date=it},label={Text("Date YYYY-MM-DD")},singleLine=true)
   Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){OutlinedTextField(start,{start=it},Modifier.weight(1f),label={Text("Start")});OutlinedTextField(end,{end=it},Modifier.weight(1f),label={Text("End")})}
   OutlinedTextField(place,{place=it},label={Text("Location")},singleLine=true)
   OutlinedTextField(notes,{notes=it},label={Text("Notes")},minLines=2)
   Row(verticalAlignment=Alignment.CenterVertically){Text("All-day event",Modifier.weight(1f));Switch(allDay,{allDay=it})}
   Text("Repeat",fontWeight=FontWeight.SemiBold);Row(horizontalArrangement=Arrangement.spacedBy(3.dp)){listOf("Never","Daily","Weekly","Monthly","Yearly").forEach{FilterChip(selected=repeat==it,onClick={repeat=it},label={Text(it)})}}
   Text("Calendar",fontWeight=FontWeight.SemiBold);Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){listOf("Personal","Work","Family","Birthday","Anniversary","Holiday").forEach{FilterChip(selected=group==it,onClick={group=it},label={Text(it)})}}
   Text("Event colour",fontWeight=FontWeight.SemiBold);Row(horizontalArrangement=Arrangement.spacedBy(3.dp)){listOf("Blue","Red","Green","Purple","Orange").forEach{FilterChip(selected=color==it,onClick={color=it},label={Text(it)})}}
   Text("Primary alert",fontWeight=FontWeight.SemiBold);Column{listOf("None","At time","10 minutes before","1 hour before","1 day before").forEach{FilterChip(selected=alert==it,onClick={alert=it},label={Text(it)})}}
   Text("Additional reminders",fontWeight=FontWeight.SemiBold)
   listOf("1 hour before","1 day before","1 week before").forEach { r -> Row(verticalAlignment=Alignment.CenterVertically){Checkbox(reminders.contains(r),{checked->reminders=if(checked)(reminders+";"+r)else reminders.split(";").filter{it!=r}.joinToString(";")});Text(r)} }
  }
 },confirmButton={TextButton(onClick={if(title.isNotBlank()&&valid(date))save(Event(old?.id?:System.currentTimeMillis(),title.trim(),date,start,end,place,notes,group,alert,repeat,allDay,reminders,color))}){Text("Save")}},
 dismissButton={Row{if(old!=null)TextButton(onClick={delete(old.id)}){Text("Delete",color=Color.Red)};TextButton(onClick=close){Text("Cancel")}}})
}

class CalanderReminderReceiver : BroadcastReceiver() {
 override fun onReceive(context: Context, intent: Intent) {
  val manager=context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
  if(Build.VERSION.SDK_INT>=33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) return
  val title=intent.getStringExtra("title") ?: "Calander reminder"
  val body=intent.getStringExtra("body") ?: "You have an upcoming event."
  val notification=Notification.Builder(context,"calander_events")
   .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
   .setContentTitle(title)
   .setContentText(body)
   .setAutoCancel(true)
   .build()
  manager.notify(intent.getIntExtra("notification_id", title.hashCode()),notification)
 }
}

private fun createCalanderNotificationChannel(context: Context) {
 if(Build.VERSION.SDK_INT>=26) {
  val channel=NotificationChannel("calander_events","Calendar reminders",NotificationManager.IMPORTANCE_DEFAULT)
  channel.description="Reminders for your Calander events"
  (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
 }
}

private fun scheduleCalanderReminders(context: Context, events: List<Event>) {
 val alarm=context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
 val now=System.currentTimeMillis()
 events.forEach { event ->
  val moments=linkedSetOf<String>()
  if(event.alert!="None") moments.add(event.alert)
  event.reminders.split(";").filter{it.isNotBlank()}.forEach{moments.add(it)}
  val dates=nextOccurrenceDates(event,now,10)
  dates.forEach { occurrenceDate ->
   val timeText=if(event.allDay) "09:00" else event.start
   val start=try {
    SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.US).apply{isLenient=false}.parse(occurrenceDate+" "+timeText)?.time ?: 0L
   } catch(e:Exception) { 0L }
   if(start<=now) return@forEach
   moments.forEach { reminder ->
    val offset=when(reminder) {
     "At time" -> 0L
     "10 minutes before" -> 10*60*1000L
     "1 hour before" -> 60*60*1000L
     "1 day before" -> 24*60*60*1000L
     "1 week before" -> 7*24*60*60*1000L
     else -> -1L
    }
    if(offset>=0) {
     val trigger=start-offset
     if(trigger>now) {
      val requestCode=(event.id.toString()+occurrenceDate+reminder).hashCode()
      val intent=Intent(context,CalanderReminderReceiver::class.java).apply {
       putExtra("title",event.title)
       putExtra("body",if(event.allDay) "All-day event on $occurrenceDate" else "Starts at ${event.start} on $occurrenceDate")
       putExtra("notification_id",requestCode)
      }
      val pending=PendingIntent.getBroadcast(context,requestCode,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
      try { alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,pending) }
      catch(e:SecurityException) { alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,pending) }
     }
    }
   }
  }
 }
}

internal fun occursOnDate(event:Event, date:String):Boolean {
 if(date<event.date) return false
 if(event.repeat=="Never") return date==event.date
 val base=parseCal(event.date)
 val target=parseCal(date)
 return when(event.repeat) {
  "Daily" -> true
  "Weekly" -> base.get(Calendar.DAY_OF_WEEK)==target.get(Calendar.DAY_OF_WEEK)
  "Monthly" -> base.get(Calendar.DAY_OF_MONTH)==target.get(Calendar.DAY_OF_MONTH)
  "Yearly" -> base.get(Calendar.MONTH)==target.get(Calendar.MONTH) && base.get(Calendar.DAY_OF_MONTH)==target.get(Calendar.DAY_OF_MONTH)
  else -> date==event.date
 }
}

private fun nextOccurrenceDates(event:Event, now:Long, limit:Int):List<String> {
 val result=mutableListOf<String>()
 val base=parseCal(event.date)
 val cursor=Calendar.getInstance().apply {
  timeInMillis=maxOf(now,base.timeInMillis)
  set(Calendar.HOUR_OF_DAY,0);set(Calendar.MINUTE,0);set(Calendar.SECOND,0);set(Calendar.MILLISECOND,0)
 }
 val end=Calendar.getInstance().apply{timeInMillis=cursor.timeInMillis;add(Calendar.DAY_OF_YEAR,400)}
 while(!cursor.after(end) && result.size<limit) {
  val date=key(cursor.get(Calendar.YEAR),cursor.get(Calendar.MONTH),cursor.get(Calendar.DAY_OF_MONTH))
  if(occursOnDate(event,date)) result.add(date)
  cursor.add(Calendar.DAY_OF_YEAR,1)
 }
 return result
}


private fun syncCalendarProvider(context: Context, events: List<Event>): String {
 if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED || context.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) != PackageManager.PERMISSION_GRANTED) return "Calendar permission is required."
 val resolver=context.contentResolver
 val calendars=resolver.query(CalendarContract.Calendars.CONTENT_URI,arrayOf(CalendarContract.Calendars._ID,CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL),"${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL}>=?",arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString()),null)
 var calendarId:Long?=null
 calendars?.use { if(it.moveToFirst()) calendarId=it.getLong(0) }
 if(calendarId==null) return "No writable calendar found. Add a Google or device calendar to Android first."
 val packageName=context.packageName
 var exported=0
 events.forEach { event ->
  val start=try{SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.US).apply{isLenient=false}.parse(event.date+" "+if(event.allDay)"00:00" else event.start)?.time?:0L}catch(e:Exception){0L}
  val end=try{SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.US).apply{isLenient=false}.parse(event.date+" "+if(event.allDay)"23:59" else event.end)?.time?:start+3600000L}catch(e:Exception){start+3600000L}
  if(start<=0L)return@forEach
  val marker="calander-event-${event.id}"
  val existing=resolver.query(CalendarContract.Events.CONTENT_URI,arrayOf(CalendarContract.Events._ID),CalendarContract.Events.CUSTOM_APP_URI+"=?",arrayOf(marker),null)
  val exists=existing?.use{it.moveToFirst()}?:false
  if(!exists){
   val values=ContentValues().apply{
    put(CalendarContract.Events.CALENDAR_ID,calendarId!!)
    put(CalendarContract.Events.TITLE,event.title)
    put(CalendarContract.Events.DTSTART,start)
    put(CalendarContract.Events.DTEND,if(end>start)end else start+3600000L)
    put(CalendarContract.Events.EVENT_TIMEZONE,java.util.TimeZone.getDefault().id)
    put(CalendarContract.Events.DESCRIPTION,event.notes)
    put(CalendarContract.Events.EVENT_LOCATION,event.place)
    put(CalendarContract.Events.ALL_DAY,if(event.allDay)1 else 0)
    put(CalendarContract.Events.CUSTOM_APP_PACKAGE,packageName)
    put(CalendarContract.Events.CUSTOM_APP_URI,marker)
   }
   if(resolver.insert(CalendarContract.Events.CONTENT_URI,values)!=null)exported++
  }
 }
 val imported=mutableListOf<Event>()
 val from=Calendar.getInstance().apply{add(Calendar.YEAR,-2)}.timeInMillis
 val to=Calendar.getInstance().apply{add(Calendar.YEAR,5)}.timeInMillis
 val projection=arrayOf(CalendarContract.Events._ID,CalendarContract.Events.TITLE,CalendarContract.Events.DTSTART,CalendarContract.Events.DTEND,CalendarContract.Events.EVENT_LOCATION,CalendarContract.Events.DESCRIPTION,CalendarContract.Events.ALL_DAY,CalendarContract.Events.CUSTOM_APP_PACKAGE)
 resolver.query(CalendarContract.Events.CONTENT_URI,projection,"${CalendarContract.Events.DTSTART}>=? AND ${CalendarContract.Events.DTSTART}<=?",arrayOf(from.toString(),to.toString()),CalendarContract.Events.DTSTART+" ASC")?.use{cursor->
  val known=events.map{it.id}.toSet()
  while(cursor.moveToNext()){
   val pkg=cursor.getString(7)
   val providerId=cursor.getLong(0)
   val localId=-providerId
   if(pkg==packageName||localId in known)continue
   val startMillis=cursor.getLong(2)
   val c=Calendar.getInstance().apply{timeInMillis=startMillis}
   val allDay=cursor.getInt(6)==1
   val endC=Calendar.getInstance().apply{timeInMillis=cursor.getLong(3)}
   imported.add(Event(localId,cursor.getString(1)?:"Untitled event",SimpleDateFormat("yyyy-MM-dd",Locale.US).format(c.time),if(allDay)"00:00" else SimpleDateFormat("HH:mm",Locale.US).format(c.time),if(allDay)"23:59" else SimpleDateFormat("HH:mm",Locale.US).format(endC.time),cursor.getString(4)?:"",cursor.getString(5)?:"","Imported","None","Never",allDay,"","Blue"))
  }
 }
 if(imported.isNotEmpty())context.getSharedPreferences("tithi",Context.MODE_PRIVATE).edit().putString("events",writeEvents(events+imported)).apply()
 return "Sync finished: $exported app event(s) exported and ${imported.size} event(s) imported."
}

private fun today()=key(Calendar.getInstance().get(Calendar.YEAR),Calendar.getInstance().get(Calendar.MONTH),Calendar.getInstance().get(Calendar.DAY_OF_MONTH))
private fun key(y:Int,m:Int,d:Int)=String.format(Locale.US,"%04d-%02d-%02d",y,m+1,d)
private fun monthName(m:Int)=SimpleDateFormat("MMMM",Locale.getDefault()).format(Calendar.getInstance().apply{set(Calendar.MONTH,m)}.time)
private fun parseCal(s:String)=Calendar.getInstance().apply{time=try{SimpleDateFormat("yyyy-MM-dd",Locale.US).parse(s)?:Date()}catch(e:Exception){Date()}}
private fun formatDate(s:String)=SimpleDateFormat("EEEE, d MMMM",Locale.getDefault()).format(parseCal(s).time)
private fun valid(s:String)=try{SimpleDateFormat("yyyy-MM-dd",Locale.US).apply{isLenient=false}.parse(s)!=null}catch(e:Exception){false}
private fun readEvents(raw:String):List<Event> = try{val a=JSONArray(raw);(0 until a.length()).map{val o=a.getJSONObject(it);Event(o.optLong("id"),o.optString("title"),o.optString("date"),o.optString("start"),o.optString("end"),o.optString("place"),o.optString("notes"),o.optString("group","Personal"),o.optString("alert","None"),o.optString("repeat","Never"),o.optBoolean("allDay",false),o.optString("reminders",""),o.optString("color","Blue"))}}catch(e:Exception){emptyList()}
private fun writeEvents(list:List<Event>):String{val a=JSONArray();list.forEach{a.put(JSONObject().put("id",it.id).put("title",it.title).put("date",it.date).put("start",it.start).put("end",it.end).put("place",it.place).put("notes",it.notes).put("group",it.group).put("alert",it.alert).put("repeat",it.repeat).put("allDay",it.allDay).put("reminders",it.reminders).put("color",it.color))};return a.toString()}

private fun readTasks(raw:String):List<Task> = try { val a=JSONArray(raw);(0 until a.length()).map{val o=a.getJSONObject(it);Task(o.optLong("id"),o.optString("title"),o.optBoolean("done"),o.optString("dueDate",""),o.optString("priority","Normal"),o.optString("category","Personal"))} } catch(e:Exception){emptyList()}
private fun writeTasks(list:List<Task>):String { val a=JSONArray();list.forEach{a.put(JSONObject().put("id",it.id).put("title",it.title).put("done",it.done).put("dueDate",it.dueDate).put("priority",it.priority).put("category",it.category))};return a.toString() }
