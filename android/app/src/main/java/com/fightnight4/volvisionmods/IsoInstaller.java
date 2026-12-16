package com.fightnight4.volvisionmods;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Copies the game's files out of the user's own Xbox 360 disc image (XDVDFS).
 * Refuses images whose default.xex is not the one this port was built from,
 * and writes default.xex last so an interrupted install is not mistaken for a
 * finished one.
 */
final class IsoInstaller {
    private static final int SECTOR = 2048;
    private static final byte[] MAGIC = "MICROSOFT*XBOX*MEDIA".getBytes(StandardCharsets.US_ASCII);
    // Where the game partition starts in the disc image layouts in circulation
    // (bare partition, XGD1, XGD2, XGD3).
    private static final long[] PARTITION_OFFSETS = {0x0L, 0xFD90000L, 0x2080000L, 0x18300000L};
    private static final int ATTRIBUTE_DIRECTORY = 0x10;
    private static final int MAX_DEPTH = 32;

    // The executable this port is recompiled from: Fight Night Round 4
    // (USA, Europe), title 45410894.
    private static final long EXPECTED_XEX_SIZE = 16723968L;
    private static final long EXPECTED_XEX_FNV1A = 0x0FBF9F446D1BB5BFL;

    /** Whether size and FNV-1a hash are those of the default.xex this port was built for. */
    static boolean isExpectedXex(long size, long hash) {
        return size == EXPECTED_XEX_SIZE && hash == EXPECTED_XEX_FNV1A;
    }

    final AtomicLong bytesDone = new AtomicLong();
    final AtomicLong bytesTotal = new AtomicLong();
    final AtomicBoolean cancel = new AtomicBoolean();

    private static final class Entry {
        final String path;
        final long offset;
        final long size;

        Entry(String path, long offset, long size) {
            this.path = path;
            this.offset = offset;
            this.size = size;
        }
    }

    /** Installs into gameFolder. Throws IOException with a message meant for the user. */
    void install(FileChannel iso, File gameFolder) throws IOException {
        long partition = findPartition(iso);
        ByteBuffer root = read(iso, partition + 32L * SECTOR + MAGIC.length, 8);
        List<Entry> files = new ArrayList<>();
        listDirectory(iso, partition, root.getInt(0) & 0xFFFFFFFFL, root.getInt(4) & 0xFFFFFFFFL,
                "", 0, files);

        Entry xex = null;
        long total = 0;
        List<Entry> others = new ArrayList<>();
        for (Entry file : files) {
            // Console system update data: not part of the game.
            if (file.path.toLowerCase().startsWith("$systemupdate/")) {
                continue;
            }
            if (file.path.equalsIgnoreCase("default.xex")) {
                xex = file;
            } else {
                others.add(file);
            }
            total += file.size;
        }
        if (xex == null) {
            throw new IOException("The disc image has no default.xex, so it is not a game disc.");
        }
        if (xex.size != EXPECTED_XEX_SIZE) {
            throw new IOException("This disc image is a different game or a different release. "
                    + "This port needs Fight Night Round 4 (USA, Europe) for Xbox 360.");
        }
        bytesTotal.set(total);
        bytesDone.set(0);

        if (!gameFolder.isDirectory() && !gameFolder.mkdirs()) {
            throw new IOException("Could not create " + gameFolder + ".");
        }
        if (gameFolder.getUsableSpace() < total) {
            throw new IOException("Not enough free space: the game needs "
                    + (total >> 20) + " MB in " + gameFolder + ".");
        }
        // What the disc contained, kept for the diagnostics log.
        try (java.io.PrintWriter manifest = new java.io.PrintWriter(
                new File(gameFolder, "install-manifest.txt"), "UTF-8")) {
            manifest.println("disc: " + files.size() + " files, " + (total >> 20) + " MB, image "
                    + (iso.size() >> 20) + " MB");
            for (Entry file : files) {
                manifest.println(file.size + " " + file.path);
            }
        } catch (IOException ignored) {
            // Diagnostics only.
        }
        for (Entry file : others) {
            copyOut(iso, file, new File(gameFolder, file.path), false);
        }
        // Checked while being copied under a temporary name, so a wrong
        // executable is never left behind as default.xex.
        File partial = new File(gameFolder, "default.xex.partial");
        long hash = copyOut(iso, xex, partial, true);
        if (hash != EXPECTED_XEX_FNV1A) {
            partial.delete();
            throw new IOException("This disc image is a different release of the game. "
                    + "This port needs Fight Night Round 4 (USA, Europe) for Xbox 360.");
        }
        File target = new File(gameFolder, "default.xex");
        if (!partial.renameTo(target)) {
            throw new IOException("Could not finish the installation in " + gameFolder + ".");
        }
    }

    private static ByteBuffer read(FileChannel iso, long offset, int size) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
        while (buffer.hasRemaining()) {
            int count = iso.read(buffer, offset + buffer.position());
            if (count < 0) {
                throw new IOException("The disc image ends unexpectedly (it may be incomplete).");
            }
        }
        buffer.flip();
        return buffer;
    }

    private static long findPartition(FileChannel iso) throws IOException {
        for (long offset : PARTITION_OFFSETS) {
            if (offset + 32L * SECTOR + MAGIC.length > iso.size()) {
                continue;
            }
            ByteBuffer magic = read(iso, offset + 32L * SECTOR, MAGIC.length);
            if (magic.equals(ByteBuffer.wrap(MAGIC))) {
                return offset;
            }
        }
        throw new IOException("This file is not an Xbox 360 disc image (no game partition found).");
    }

    // A directory is a binary tree of entries inside one table. Every table
    // offset is visited once, so a damaged image cannot cause an endless loop.
    private static void listDirectory(FileChannel iso, long partition, long sector, long size,
            String prefix, int depth, List<Entry> files) throws IOException {
        if (size == 0) {
            return;
        }
        if (depth > MAX_DEPTH || size > (64L << 20)) {
            throw new IOException("The disc image has a damaged directory structure.");
        }
        ByteBuffer table = read(iso, partition + sector * SECTOR, (int) size);
        boolean[] visited = new boolean[(int) (size / 4) + 1];
        ArrayDeque<Integer> pending = new ArrayDeque<>();
        pending.push(0);
        while (!pending.isEmpty()) {
            int position = pending.pop();
            if (position + 14 > size || visited[position / 4]) {
                continue;
            }
            visited[position / 4] = true;
            int left = table.getShort(position) & 0xFFFF;
            int right = table.getShort(position + 2) & 0xFFFF;
            if (left == 0xFFFF) {
                continue;
            }
            long startSector = table.getInt(position + 4) & 0xFFFFFFFFL;
            long length = table.getInt(position + 8) & 0xFFFFFFFFL;
            int attributes = table.get(position + 12) & 0xFF;
            int nameLength = table.get(position + 13) & 0xFF;
            if (position + 14 + nameLength > size) {
                continue;
            }
            byte[] nameBytes = new byte[nameLength];
            for (int i = 0; i < nameLength; i++) {
                nameBytes[i] = table.get(position + 14 + i);
            }
            String name = new String(nameBytes, StandardCharsets.ISO_8859_1);
            if (left != 0) {
                pending.push(left * 4);
            }
            if (right != 0) {
                pending.push(right * 4);
            }
            // Names come from the image, so nothing in them may leave the
            // install folder.
            if (name.isEmpty() || name.equals(".") || name.equals("..") || name.indexOf('/') >= 0
                    || name.indexOf('\\') >= 0 || name.indexOf('\0') >= 0) {
                throw new IOException("The disc image contains an unsafe file name.");
            }
            String path = prefix + name;
            if ((attributes & ATTRIBUTE_DIRECTORY) != 0) {
                listDirectory(iso, partition, startSector, length, path + "/", depth + 1, files);
            } else {
                files.add(new Entry(path, partition + startSector * SECTOR, length));
            }
        }
    }

    /** Copies one file out of the image; returns its FNV-1a hash when asked to compute it. */
    private long copyOut(FileChannel iso, Entry file, File destination, boolean hashIt)
            throws IOException {
        File parent = destination.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("Could not create " + parent + ".");
        }
        long hash = 0xCBF29CE484222325L;
        ByteBuffer buffer = ByteBuffer.allocate(4 << 20);
        try (FileOutputStream out = new FileOutputStream(destination)) {
            FileChannel target = out.getChannel();
            long remaining = file.size;
            long position = file.offset;
            while (remaining > 0) {
                if (cancel.get()) {
                    throw new IOException("Installation cancelled.");
                }
                buffer.clear();
                buffer.limit((int) Math.min(remaining, buffer.capacity()));
                int count = iso.read(buffer, position);
                if (count <= 0) {
                    throw new IOException("The disc image ends unexpectedly (it may be incomplete).");
                }
                buffer.flip();
                if (hashIt) {
                    byte[] bytes = buffer.array();
                    for (int i = 0; i < count; i++) {
                        hash = (hash ^ (bytes[i] & 0xFF)) * 0x100000001B3L;
                    }
                }
                while (buffer.hasRemaining()) {
                    target.write(buffer);
                }
                position += count;
                remaining -= count;
                bytesDone.addAndGet(count);
            }
        }
        return hash;
    }
}
