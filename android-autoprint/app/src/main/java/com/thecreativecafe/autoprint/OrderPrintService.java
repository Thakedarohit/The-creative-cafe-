package com.thecreativecafe.autoprint;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import androidx.core.app.NotificationCompat;
import com.google.firebase.Timestamp;
import com.google.firebase.firestore.*;
import java.util.*;
import java.util.concurrent.*;

public class OrderPrintService extends Service {
    private static final String CHANNEL = "cafe_auto_print";
    private FirebaseFirestore db;
    private ListenerRegistration listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Object queueLock = new Object();
    private final TreeMap<Integer, PrintTask> pending = new TreeMap<>();
    private boolean processing = false;
    private Runnable retry;
    private PowerManager.WakeLock wakeLock;

    private static class PrintTask {
        final String id;
        final Map<String,Object> data;
        PrintTask(String id, Map<String,Object> data) {
            this.id = id;
            this.data = new HashMap<>(data);
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TheCreativeCafe:AutoPrint");
        wakeLock.setReferenceCounted(false);
        wakeLock.acquire();
        createChannel();
        Notification n = new NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("The Creative Cafe Auto Print")
            .setContentText("નવા ઓર્ડરની રાહ જોઈ રહ્યું છે")
            .setOngoing(true).build();
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(11, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        else startForeground(11, n);

        SharedPreferences prefs = getSharedPreferences("printed_orders", MODE_PRIVATE);
        if (!prefs.contains("first_started_at"))
            prefs.edit().putLong("first_started_at", System.currentTimeMillis()).apply();
        final long firstStartedAt = prefs.getLong("first_started_at", System.currentTimeMillis());

        db = FirebaseFirestore.getInstance();
        listener = db.collection("orders").addSnapshotListener((snap, error) -> {
            if (error != null || snap == null) {
                if (error != null) updateNotification("Firebase જોડાણની ભૂલ: " + error.getMessage());
                return;
            }
            synchronized (queueLock) {
                for (DocumentSnapshot doc : snap.getDocuments()) {
                    String status = doc.getString("status");
                    Timestamp created = doc.getTimestamp("createdAt");
                    if (!"New Order".equalsIgnoreCase(status) || created == null
                            || created.toDate().getTime() < firstStartedAt) continue;

                    String id = doc.getId();
                    if (isPrinted(id)) {
                        removeFromQueue(id);
                        continue;
                    }
                    String printStatus = doc.getString("printStatus");
                    if ("Printed".equalsIgnoreCase(printStatus)) {
                        getSharedPreferences("printed_orders", MODE_PRIVATE).edit().putBoolean(id, true).apply();
                        removeFromQueue(id);
                        continue;
                    }
                    Number tokenValue = doc.get("tokenNumber") instanceof Number
                            ? (Number) doc.get("tokenNumber") : null;
                    if (tokenValue == null) {
                        updateNotification("Token નંબર વગરનો ઓર્ડર કતારમાં અટક્યો છે");
                        continue;
                    }
                    if (printStatus == null || "Pending".equalsIgnoreCase(printStatus)
                            || "Failed".equalsIgnoreCase(printStatus)
                            || "Printing".equalsIgnoreCase(printStatus)) {
                        pending.put(tokenValue.intValue(), new PrintTask(id, doc.getData()));
                    }
                }
            }
            processNext();
        });
        retry = new Runnable() {
            @Override public void run() {
                processNext();
                handler.postDelayed(this, 20000);
            }
        };
        handler.postDelayed(retry, 20000);
    }

    private void removeFromQueue(String id) {
        Iterator<Map.Entry<Integer, PrintTask>> it = pending.entrySet().iterator();
        while (it.hasNext()) if (it.next().getValue().id.equals(id)) it.remove();
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel c = new NotificationChannel(CHANNEL, "Cafe Auto Print", NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(c);
        }
    }

    private boolean isPrinted(String id) {
        return getSharedPreferences("printed_orders", MODE_PRIVATE).getBoolean(id, false);
    }

    private void processNext() {
        final PrintTask task;
        synchronized (queueLock) {
            if (processing || pending.isEmpty()) return;
            processing = true;
            task = pending.firstEntry().getValue();
        }
        worker.execute(() -> {
            boolean success = false;
            String message = "";
            try {
                String address = getSharedPreferences("cafe_print", MODE_PRIVATE).getString("printer_address", null);
                if (address == null) throw new Exception("Bluetooth પ્રિન્ટર પસંદ કરેલું નથી");
                ReceiptPrinter.print(this, address, task.id, task.data);
                getSharedPreferences("printed_orders", MODE_PRIVATE).edit().putBoolean(task.id, true).apply();
                Map<String, Object> printUpdate = new HashMap<>();
                printUpdate.put("printStatus", "Printed");
                printUpdate.put("printedAt", FieldValue.serverTimestamp());
                printUpdate.put("printError", FieldValue.delete());
                db.collection("orders").document(task.id).update(printUpdate);
                synchronized (queueLock) { removeFromQueue(task.id); }
                success = true;
            } catch (Exception e) {
                message = e.getMessage() == null ? "Unknown print error" : e.getMessage();
                Map<String, Object> failureUpdate = new HashMap<>();
                failureUpdate.put("printStatus", "Failed");
                failureUpdate.put("printError", message);
                db.collection("orders").document(task.id).update(failureUpdate);
            } finally {
                synchronized (queueLock) { processing = false; }
                final boolean printed = success;
                final String detail = message;
                handler.post(() -> {
                    if (printed) {
                        updateNotification("ઓર્ડર #" + task.data.get("tokenNumber") + " પ્રિન્ટ થયો");
                        processNext();
                    } else {
                        updateNotification("ઓર્ડર #" + task.data.get("tokenNumber") + " બાકી છે: " + detail);
                        handler.postDelayed(this::processNext, 20000);
                    }
                });
            }
        });
    }

    private void updateNotification(String message) {
        Notification n = new NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("The Creative Cafe Auto Print")
            .setContentText(message).setOngoing(true).build();
        getSystemService(NotificationManager.class).notify(11, n);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) { return START_STICKY; }
    @Override public void onDestroy() {
        if (listener != null) listener.remove();
        if (retry != null) handler.removeCallbacks(retry);
        worker.shutdownNow();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }
    @Override public android.os.IBinder onBind(Intent intent) { return null; }
}
