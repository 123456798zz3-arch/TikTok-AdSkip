package app.adskip.setup;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/** Собирает новый файл из старого и разницы, которую сделал mod/setup/pc/…/Diff.java. */
final class Delta {
    private Delta() {}

    static byte[] apply(byte[] old, byte[] diff) throws IOException {
        byte[] out = new byte[new DataInputStream(new ByteArrayInputStream(diff)).readInt()];
        DataInputStream[] in = new DataInputStream[3];
        for (int i = 0, at = 4; i < 3; i++) {
            int n = new DataInputStream(new ByteArrayInputStream(diff, at, 4)).readInt();
            in[i] = new DataInputStream(new BufferedInputStream(new InflaterInputStream(new ByteArrayInputStream(diff, at + 4, n), new Inflater(true)), 1 << 16));
            at += 4 + n;
        }
        int from = 0, to = 0;
        while (to < out.length) {
            // Сколько байтов сложить со старыми, сколько взять новых и на сколько потом сдвинуться по старому файлу.
            int same = in[0].readInt(), fresh = in[0].readInt(), jump = in[0].readInt();
            if (same < 0 || fresh < 0 || same > out.length - to - fresh || from < 0 || same > old.length - from) throw new IOException("разница повреждена");
            in[1].readFully(out, to, same);
            for (int i = 0; i < same; i++) out[to + i] += old[from + i];
            in[2].readFully(out, to + same, fresh);
            to += same + fresh;
            from += same + jump;
        }
        return out;
    }
}
