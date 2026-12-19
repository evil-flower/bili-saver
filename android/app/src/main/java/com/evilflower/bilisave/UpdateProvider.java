package com.evilflower.bilisave;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * 把「检查更新」下载到 cache/update/ 的安装包通过 content:// 提供给系统安装器
 * （FileProvider 的零依赖替代，只读、只允许该目录下的 .apk 文件）。
 */
public class UpdateProvider extends ContentProvider {

    public static final String AUTHORITY = "com.evilflower.bilisave.updates";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        String name = uri == null ? null : uri.getLastPathSegment();
        if (name == null || !name.matches("[A-Za-z0-9._-]+\\.apk") || getContext() == null) {
            throw new FileNotFoundException("bad update uri");
        }
        File f = new File(new File(getContext().getCacheDir(), "update"), name);
        if (!f.isFile()) throw new FileNotFoundException("update apk missing");
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return "application/vnd.android.package-archive";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs,
                        String sortOrder) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
