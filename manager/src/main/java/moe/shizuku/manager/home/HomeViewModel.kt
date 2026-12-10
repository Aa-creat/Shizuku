package moe.shizuku.manager.home

import android.content.pm.PackageManager
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import moe.shizuku.manager.Manifest
import moe.shizuku.manager.application
import moe.shizuku.manager.model.ServiceStatus
import moe.shizuku.manager.utils.Logger.LOGGER
import moe.shizuku.manager.utils.ShizukuSystemApis
import rikka.lifecycle.Resource
import rikka.shizuku.Shizuku

class HomeViewModel : ViewModel() {

    private val _serviceStatus = MutableLiveData<Resource<ServiceStatus>>()
    val serviceStatus = _serviceStatus as LiveData<Resource<ServiceStatus>>

    private val _shouldShowRebootDialog = MutableLiveData(false)
    val shouldShowRebootDialog: LiveData<Boolean> = _shouldShowRebootDialog

    private val _shouldShowUninstallDialog = MutableLiveData(false)
    val shouldShowUninstallDialog: LiveData<Boolean> = _shouldShowUninstallDialog

    private fun checkInstalledPermissions() {
        val pm = application.packageManager
        try {
            val permissionGroup = pm.getPermissionGroupInfo(Manifest.permission_group.API, 0)
            val permission = pm.getPermissionInfo(Manifest.permission.API_V23, 0)
            val duplicate =
                permission.packageName != application.packageName ||
                    permissionGroup.packageName != application.packageName
            _shouldShowUninstallDialog.postValue(duplicate)
            _shouldShowRebootDialog.postValue(false)
        } catch (_: PackageManager.NameNotFoundException) {
            _shouldShowRebootDialog.postValue(true)
            _shouldShowUninstallDialog.postValue(false)
        } catch (tr: Throwable) {
            LOGGER.w(tr, "checkInstalledPermissions")
        }
    }

    private fun load(): ServiceStatus {
        checkInstalledPermissions()

        if (!Shizuku.pingBinder()) {
            return ServiceStatus()
        }

        val uid = Shizuku.getUid()
        val apiVersion = Shizuku.getVersion()
        val patchVersion = Shizuku.getServerPatchVersion()
        val seContext = if (apiVersion >= 6) {
            try {
                Shizuku.getSELinuxContext()
            } catch (tr: Throwable) {
                LOGGER.w(tr, "getSELinuxContext")
                null
            }
        } else null
        val canGrantRuntimePermission =
            Shizuku.checkRemotePermission("android.permission.GRANT_RUNTIME_PERMISSIONS") == PackageManager.PERMISSION_GRANTED

        // Before a526d6bb, server will not exit on uninstall, manager installed later will get not permission
        // Run a random remote transaction here, report no permission as not running
        ShizukuSystemApis.checkPermission(Manifest.permission.API_V23, application.packageName, 0)
        return ServiceStatus(
            uid = uid,
            apiVersion = apiVersion,
            patchVersion = patchVersion,
            seContext = seContext,
            canGrantRuntimePermission = canGrantRuntimePermission
        )
    }

    fun reload() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val status = load()
                _serviceStatus.postValue(Resource.success(status))
            } catch (e: CancellationException) {

            } catch (e: Throwable) {
                _serviceStatus.postValue(Resource.error(e, ServiceStatus()))
            }
        }
    }
}
