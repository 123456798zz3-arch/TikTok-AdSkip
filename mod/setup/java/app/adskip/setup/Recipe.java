package app.adskip.setup;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Что скачать и что должно получиться. Пишет его при выпуске mod/setup/pc/…/Goods.java. */
final class Recipe {
    /** Кусок оригинала: где лежит, сколько занимает и какой у него отпечаток. */
    static final class Chunk {
        final long at;
        final int size;
        final byte[] sha;

        Chunk(long at, int size, byte[] sha) {
            this.at = at;
            this.size = size;
            this.sha = sha;
        }
    }

    /** Имя пакета, версия TikTok, страница, где этот файл можно скачать самому, и страница со свежим установщиком. */
    String target, version, page, home;
    /** Номер сборки мода. */
    int build;
    /** Размер оригинала, готового мода и библиотек, которые Android распакует из него при установке. */
    long whole, size, libs;
    /** Отпечаток всего готового мода без подписи. null: ещё не посчитан. */
    byte[] digest;
    final List<String> links = new ArrayList<>();
    final List<Chunk> chunks = new ArrayList<>();

    static Recipe read(InputStream in) throws IOException {
        Recipe r = new Recipe();
        try (BufferedReader b = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String line; (line = b.readLine()) != null; ) {
                String[] p = line.split(" ");
                switch (p[0]) {
                    case "target": r.target = p[1]; break;
                    case "version": r.version = p[1]; break;
                    case "page": r.page = p[1]; break;
                    case "home": r.home = p[1]; break;
                    case "build": r.build = Integer.parseInt(p[1]); break;
                    case "whole": r.whole = Long.parseLong(p[1]); break;
                    case "size": r.size = Long.parseLong(p[1]); break;
                    case "libs": r.libs = Long.parseLong(p[1]); break;
                    case "digest": r.digest = bytes(p[1]); break;
                    case "link": r.links.add(p[1]); break;
                    case "chunk": r.chunks.add(new Chunk(Long.parseLong(p[1]), Integer.parseInt(p[2]), bytes(p[3]))); break;
                    default: throw new IOException("непонятная строка рецепта: " + p[0]);
                }
            }
        } catch (RuntimeException e) {
            throw new IOException("рецепт повреждён", e);
        }
        if (r.target == null || r.version == null || r.page == null || r.home == null || r.links.isEmpty() || r.chunks.isEmpty()) throw new IOException("рецепт неполный");
        return r;
    }

    /** Сколько всего докачивать. */
    long need() {
        long n = 0;
        for (Chunk c : chunks) n += c.size;
        return n;
    }

    static byte[] bytes(String hex) {
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        return out;
    }

    static String hex(byte[] a) {
        StringBuilder s = new StringBuilder();
        for (byte b : a) s.append(Character.forDigit(b >> 4 & 15, 16)).append(Character.forDigit(b & 15, 16));
        return s.toString();
    }
}
