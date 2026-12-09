package no.klevenberg.homeyroomsync

import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import no.klevenberg.homeyroomsync.roomsync.RoomSyncScheduler
import no.klevenberg.homeyroomsync.view.RoomSyncScreen
import no.klevenberg.homeyroomsync.view.RoomSyncViewModel

@AndroidEntryPoint
class MainActivity:ComponentActivity() {
  private val viewModel:RoomSyncViewModel by viewModels()
  private lateinit var permissionsManager:PermissionsManager
  companion object {
    private lateinit var logger:Logger
    fun showError(caller:Any,message:String) {
      if(::logger.isInitialized)logger.log(caller,message,Logger.LogLevel.ERROR)
    }
    fun showWarning(caller:Any,message:String) {
      if(::logger.isInitialized)logger.log(caller,message,Logger.LogLevel.WARNING)
    }
    fun showInfo(caller:Any,message:String) {
      if(::logger.isInitialized)logger.log(caller,message,Logger.LogLevel.INFO)
    }
    fun showDebug(caller:Any,message:String) {
      if(::logger.isInitialized)logger.log(caller,message,Logger.LogLevel.DEBUG)
    }
  }

  override fun onCreate(savedInstanceState:Bundle?) {
    super.onCreate(savedInstanceState)
    logger=Logger(this)
    permissionsManager=PermissionsManager(lifecycleScope,this,viewModel.client)
    RoomSyncScheduler.ensure(this)
    enableEdgeToEdge()
    setContent {
      MaterialTheme {
        RoomSyncScreen(viewModel,permissionsManager)
      }
    }
  }
}

private class Logger(private val activity:ComponentActivity) {
  enum class LogLevel {ERROR,WARNING,INFO,DEBUG}
  fun log(caller:Any,message:String,level:LogLevel) {
    when(level) {
      LogLevel.ERROR->Log.e(caller.javaClass.simpleName,message)
      LogLevel.WARNING->Log.w(caller.javaClass.simpleName,message)
      LogLevel.INFO->Log.i(caller.javaClass.simpleName,message)
      LogLevel.DEBUG->Log.d(caller.javaClass.simpleName,message)
    }
    if(level!=LogLevel.DEBUG && level!=LogLevel.WARNING)
      Toast.makeText(activity,message,Toast.LENGTH_LONG).show()
  }
}
