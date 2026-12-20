package io.github.abe238.reader;

import android.os.Debug;
import android.os.Parcel;
import android.os.Process;
import android.os.SystemClock;

import java.io.File;
import java.io.FileInputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/** What the test screen can do inside the process that draws. */
public final class PdfHooks {
    static final int SLEEP = 101, DIE = 102, STATS = 103, PROBE = 104;

    public static boolean run(int code, Parcel in, Parcel reply) {
        if (code == SLEEP) SystemClock.sleep(in.readInt());  // Sent without waiting for a reply, it holds up the next question.
        else if (code == DIE) {
            int ms = in.readInt();
            new Thread(() -> { SystemClock.sleep(ms); Process.killProcess(Process.myPid()); }).start();
        } else if (code == STATS) {
            Runtime.getRuntime().gc();
            for (int n : stats()) reply.writeInt(n);
        } else if (code == PROBE) reply.writeString(probe(in.readString(), in.readInt()));
        else return false;
        return true;
    }

    /** Open files, memory in KB, threads. */
    static int[] stats() { return new int[] { new File("/proc/self/fd").list().length, (int) Debug.getPss(), new File("/proc/self/task").list().length }; }

    static String probe(String path, int port) {
        String s;
        try (FileInputStream f = new FileInputStream(path)) { s = "file yes"; } catch (Exception x) { s = "file no"; }
        s += new File(path).getParentFile().list() != null ? ", folder yes" : ", folder no";
        try (Socket k = new Socket()) { k.connect(new InetSocketAddress("127.0.0.1", port), 3000); s += ", network yes"; } catch (Exception x) { s += ", network no"; }
        return s;
    }
}
