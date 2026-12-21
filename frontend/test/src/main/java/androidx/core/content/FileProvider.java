package androidx.core.content;

import android.content.Context;
import android.net.Uri;

import java.io.File;

public class FileProvider {
    public static Uri getUriForFile(Context ctx, String authority, File f) {
        return new Uri.Builder().scheme("content").authority(authority).path(f.getPath()).build();
    }
}
