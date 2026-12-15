package com.cty.cordova.appinstaller;

import org.apache.cordova.BuildHelper;
import org.apache.cordova.CallbackContext;
import org.apache.cordova.CordovaPlugin;
import org.apache.cordova.LOG;
import org.json.JSONArray;
import org.json.JSONException;

import android.content.Intent;
import android.content.ClipData;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import java.io.File;

public class InstallApp extends CordovaPlugin {
    private static final String LOG_TAG = "InstallApp";
    private CallbackContext _callbackContext = null;
    private String _path = "";
    
    @Override
    public boolean execute(String action, JSONArray args, CallbackContext callbackContext) throws JSONException {
        this._callbackContext = callbackContext;
        String applicationId = (String) BuildHelper.getBuildConfigValue(cordova.getActivity(), "APPLICATION_ID");
        applicationId = preferences.getString("applicationId", applicationId);
        if (applicationId == null || applicationId.length() == 0) {
            applicationId = cordova.getActivity().getPackageName();
        }
        
        if ("Install".equals(action)) {
            String path = args.getString(0);
            path = normalizeApkPath(path, applicationId);
            this._path = path;
            this.install(path, callbackContext);
            return true;
        }
        return false;
    }

    private String normalizeApkPath(String path, String applicationId) {
        if (path == null || path.length() == 0) {
            return path;
        }

        if (path.startsWith("content://")) {
            return path;
        }

        String filePath = null;
        if (path.startsWith("file://")) {
            filePath = Uri.parse(path).getPath();
        } else if (path.startsWith("/")) {
            filePath = path;
        }

        if (filePath == null) {
            return path;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            Uri uri = FileProvider.getUriForFile(
                    cordova.getActivity(),
                    applicationId + ".provider",
                    new File(filePath));
            LOG.d(LOG_TAG, "FileProvider URI: " + uri);
            return uri.toString();
        }
        return Uri.fromFile(new File(filePath)).toString();
    }

    private void install(String path, CallbackContext callbackContext) {
        try {
            if (path == null || path.length() == 0) {
                throw new IllegalArgumentException("APK path is empty");
            }

            Uri uri = Uri.parse(path);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            // 必须设置 Type 为 apk 类型
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            intent.setClipData(ClipData.newRawUri("APK", uri));
            
            // Android 7.0 以上必须添加临时授权
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            }

            // Android 8.0 及以上需要检查安装未知来源应用权限
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (!cordova.getActivity().getPackageManager().canRequestPackageInstalls()) {
                    LOG.d(LOG_TAG, "Need to enable unknown sources for this app");
                    startInstallPermissionSettingActivity();
                    return;
                }
            }
            
            cordova.getActivity().startActivity(intent);
            callbackContext.success(path);
        } catch (Exception e) {
            LOG.e(LOG_TAG, "Install failed: " + e.toString());
            callbackContext.error(e.toString());
        }
    }
   
    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent intent) {
        if (requestCode != 1219 || _callbackContext == null) {
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && cordova.getActivity().getPackageManager().canRequestPackageInstalls()) {
            install(_path, _callbackContext);
        } else {
            LOG.d(LOG_TAG, "permission denied");
            _callbackContext.error("permission denied");
        }
    }
    
    /** 
    * 跳转到设置-允许安装未知来源-页面 
    */  
    private void startInstallPermissionSettingActivity() {  
        Intent intent;
        String packageName = cordova.getActivity().getPackageName();
        try {
            intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + packageName));
            cordova.getActivity().startActivityForResult(intent, 1219);
        } catch (Exception e) {
            intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + packageName));
            cordova.getActivity().startActivityForResult(intent, 1219);
        }
    } 
}