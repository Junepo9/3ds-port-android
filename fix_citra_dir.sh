python3 -c "
import sys
src=open('port/PortActivity.kt').read()
old='        NativeLibrary.setUserDirectory(dir.absolutePath)\n'
new=old+'        try{org.citra.citra_emu.utils.PermissionsHandler.setCitraDirectory(dir.absolutePath)}catch(_:Throwable){}\n        try{val p=androidx.preference.PreferenceManager.getDefaultSharedPreferences(org.citra.citra_emu.CitraApplication.appContext);p.edit().putString(\"CITRA_DIRECTORY\",dir.absolutePath).apply()}catch(_:Throwable){}\n'
if old in src and 'PermissionsHandler.setCitraDirectory' not in src:
    open('port/PortActivity.kt','w').write(src.replace(old,new,1))
    print('patched')
" 