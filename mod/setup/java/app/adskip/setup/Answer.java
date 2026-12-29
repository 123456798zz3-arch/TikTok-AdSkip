package app.adskip.setup;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Сюда система сообщает, как идёт установка. */
public final class Answer extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        // Пока идёт сборка, отвечать может только прежняя, уже закрытая установка.
        if (!Install.busy()) Install.answer(context, intent, goAsync()::finish);
    }
}
