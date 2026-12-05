package jp.muse.cyclereminder;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 端末再起動後にアラームを張り直し、ウィジェットを更新する。 */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context ctx, Intent intent) {
        AlarmHelper.scheduleAll(ctx);
        TaskWidgetProvider.requestUpdate(ctx);
    }
}
