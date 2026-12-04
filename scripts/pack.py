
import zipfile, shutil, os
root = r"C:\Users\user\Documents\deepseek-harness\default-workspace\zm-lsposed"
base = os.path.join(root, "build", "base.apk")
out  = os.path.join(root, "build", "app-unsigned.apk")
with zipfile.ZipFile(base) as zin, zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as zout:
    for it in zin.infolist():
        zout.writestr(it, zin.read(it.filename))
    zout.write(os.path.join(root, "build", "dex", "classes.dex"), "classes.dex")
    zout.write(os.path.join(root, "app", "src", "main", "assets", "xposed_init"), "assets/xposed_init")
    zout.writestr("META-INF/xposed/scope.list", "ru.zenmoney.androidsub\n")
print("packed", os.path.getsize(out))
with zipfile.ZipFile(out) as z:
    print([i.filename for i in z.infolist()])
