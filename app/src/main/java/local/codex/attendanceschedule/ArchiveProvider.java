package local.codex.attendanceschedule;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

// Only a user-selected, hash-verified local copy may be read through a temporary URI grant.
public final class ArchiveProvider extends ContentProvider {
    static Uri uri(String id) {
        return new Uri.Builder().scheme("content").authority("local.codex.attendanceschedule.archive")
                .appendPath(id).build();
    }
    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return "image/jpeg"; }

    private TaskBook.Entry entry(Uri uri) {
        String id = uri.getLastPathSegment();
        if (!Planner.validId(id) || !uri(id).equals(uri)) return null;
        return TaskBook.find(getContext(), id);
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        TaskBook.Entry item = entry(uri);
        if (!"r".equals(mode) || !TaskBook.verified(getContext(),item)) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(TaskBook.file(getContext(),item.id),ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri,String[] projection,String selection,String[] args,String order) {
        TaskBook.Entry item = entry(uri);
        if (item == null) return null;
        File image = TaskBook.file(getContext(),item.id);
        if (projection == null) projection = new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE};
        MatrixCursor cursor = new MatrixCursor(projection);
        MatrixCursor.RowBuilder row = cursor.newRow();
        for (String key : projection) {
            if (OpenableColumns.DISPLAY_NAME.equals(key)) row.add(image.getName());
            else if (OpenableColumns.SIZE.equals(key)) row.add(image.length());
            else row.add(null);
        }
        return cursor;
    }
    @Override public Uri insert(Uri u,ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u,String w,String[] a) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u,ContentValues v,String w,String[] a) { throw new UnsupportedOperationException(); }
}
