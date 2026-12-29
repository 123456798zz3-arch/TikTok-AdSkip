package app.adskip.setup;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.util.Log;

/** Сюда система сообщает, как идёт установка. */
public final class Answer extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        int id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1);
        String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        Log.i(Install.TAG, "ответ " + status + " " + message);
        if (Install.session >= 0 && id != Install.session) return;
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Install.question = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            Install.state = Install.State.CONFIRM;
        } else if (status == PackageInstaller.STATUS_SUCCESS) Install.state = Install.State.DONE;
        else Install.fail(Install.words(status, message));
    }
}
