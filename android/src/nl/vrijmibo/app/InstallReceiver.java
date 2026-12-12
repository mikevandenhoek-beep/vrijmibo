package nl.vrijmibo.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

/** Ontvangt de uitkomst van de installatie; toont zo nodig het bevestigingsscherm van Android. */
public class InstallReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = (Intent) intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try { c.startActivity(confirm); } catch (Exception e) { }
            }
        } else if (status != PackageInstaller.STATUS_SUCCESS) {
            Toast.makeText(c, "Bijwerken is niet gelukt. Probeer het later nog eens.", Toast.LENGTH_LONG).show();
        }
    }
}
