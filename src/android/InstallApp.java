package com.cty.cordova.appinstaller;

import org.apache.cordova.BuildHelper;
import org.apache.cordova.CallbackContext;
import org.apache.cordova.CordovaPlugin;
import org.apache.cordova.LOG;
import org.json.JSONArray;
import org.json.JSONException;

import android.content.Intent;
import android.content.ClipData;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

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
            try {
                String path = args.getString(0);
                path = normalizeApkPath(path, applicationId);
                this._path = path;
                this.install(path, callbackContext);
            } catch (Exception e) {
                LOG.e(LOG_TAG, "Prepare failed: " + e.toString());
                callbackContext.error(e.getMessage() != null ? e.getMessage() : e.toString());
            }
            return true;
        }
        return false;
    }

    private String normalizeApkPath(String path, String applicationId) {
        if (path == null || path.length() == 0) {
            return path;
        }

        try {
            Uri sourceUri = Uri.parse(path);
            File sourceFile = null;

            if ("file".equals(sourceUri.getScheme())) {
                sourceFile = new File(sourceUri.getPath());
            } else if (sourceUri.getScheme() == null || sourceUri.getScheme().length() == 0) {
                sourceFile = new File(path);
            }

            File installDir = new File(cordova.getActivity().getCacheDir(), "apk-installer");
            if (!installDir.exists() && !installDir.mkdirs()) {
                throw new IllegalArgumentException("Cannot create APK cache directory");
            }

            File installFile = new File(installDir, "install.apk");
            File tempFile = new File(installDir, "install.apk.tmp");
            if (tempFile.exists()) {
                tempFile.delete();
            }

            InputStream input = null;
            if (sourceFile != null) {
                if (!sourceFile.exists() || !sourceFile.isFile()) {
                    throw new IllegalArgumentException("APK file does not exist: " + path);
                }
                if (sourceFile.length() == 0) {
                    throw new IllegalArgumentException("APK file is empty: " + path);
                }
                input = new FileInputStream(sourceFile);
            } else if ("content".equals(sourceUri.getScheme())) {
                input = cordova.getActivity().getContentResolver().openInputStream(sourceUri);
                if (input == null) {
                    throw new IllegalArgumentException("Cannot open APK URI: " + path);
                }
            } else {
                throw new IllegalArgumentException("Unsupported APK URI: " + path);
            }

            OutputStream output = null;
            try {
                output = new FileOutputStream(tempFile);
                byte[] buffer = new byte[8192];
                int count;
                long size = 0;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                    size += count;
                }
                output.flush();
                if (size == 0) {
                    throw new IllegalArgumentException("Downloaded APK is empty");
                }
            } finally {
                output.close();
                input.close();
            }

            if (installFile.exists() && !installFile.delete()) {
                throw new IllegalArgumentException("Cannot replace cached APK");
            }
            if (!tempFile.renameTo(installFile)) {
                throw new IllegalArgumentException("Cannot finalize cached APK");
            }

            PackageManager packageManager = cordova.getActivity().getPackageManager();
            PackageInfo packageInfo = packageManager.getPackageArchiveInfo(
                    installFile.getAbsolutePath(),
                    PackageManager.GET_META_DATA);
            if (packageInfo == null) {
                throw new IllegalArgumentException(
                        "Downloaded file is not a valid APK (" + installFile.length() + " bytes)");
            }
            LOG.d(LOG_TAG, "Validated APK package: " + packageInfo.packageName);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                Uri uri = FileProvider.getUriForFile(
                        cordova.getActivity(),
                        applicationId + ".provider",
                        installFile);
                LOG.d(LOG_TAG, "Prepared APK URI: " + uri);
                return uri.toString();
            }
            return Uri.fromFile(installFile).toString();
        } catch (Exception e) {
            LOG.e(LOG_TAG, "Cannot prepare APK: " + e.toString());
            throw new IllegalArgumentException(e.getMessage() != null ? e.getMessage() : e.toString());
        }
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