package cn.cqjszx.wenshu.util;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

/** 复制与系统分享。 */
public final class ShareUtils {

    private ShareUtils() {
    }

    public static void copyText(Context context, String label, String text) {
        ClipboardManager manager =
                (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (manager == null) {
            Toast.makeText(context, "剪贴板不可用", Toast.LENGTH_SHORT).show();
            return;
        }
        manager.setPrimaryClip(ClipData.newPlainText(label, text));
        Toast.makeText(context, "已复制到剪贴板", Toast.LENGTH_SHORT).show();
    }

    public static void shareText(Context context, String subject, String text) {
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_SUBJECT, subject);
        intent.putExtra(Intent.EXTRA_TEXT, text);
        startChooser(context, intent, "分享名单");
    }

    public static void shareFile(Context context, Uri uri, String mimeType, String subject) {
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType(mimeType);
        intent.putExtra(Intent.EXTRA_STREAM, uri);
        intent.putExtra(Intent.EXTRA_SUBJECT, subject);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startChooser(context, intent, "分享文件");
    }

    private static void startChooser(Context context, Intent intent, String title) {
        Intent chooser = Intent.createChooser(intent, title);
        if (!(context instanceof android.app.Activity)) {
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        try {
            context.startActivity(chooser);
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(context, "没有可用的分享应用", Toast.LENGTH_SHORT).show();
        }
    }
}
