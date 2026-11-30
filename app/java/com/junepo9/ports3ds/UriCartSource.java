package com.junepo9.ports3ds;

import android.content.ContentResolver;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import com.junepo9.ports3ds.core.CartImage;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;

/**
 * Gives the core loader seekable access to a picked document, so it can read the NCSD and
 * NCCH headers without loading a multi-gigabyte image into memory.
 *
 * Providers that hand out a non-seekable descriptor (a stream from a cloud provider) are
 * reported as such instead of being buffered.
 */
final class UriCartSource implements CartImage.Source {

    private final ParcelFileDescriptor pfd;
    private final FileChannel channel;
    private final long size;

    private UriCartSource(ParcelFileDescriptor pfd, FileChannel channel, long size) {
        this.pfd = pfd;
        this.channel = channel;
        this.size = size;
    }

    static UriCartSource open(ContentResolver cr, Uri uri) throws IOException {
        ParcelFileDescriptor pfd = cr.openFileDescriptor(uri, "r");
        if (pfd == null) {
            throw new IOException("no descriptor");
        }
        FileChannel channel = new FileInputStream(pfd.getFileDescriptor()).getChannel();
        return new UriCartSource(pfd, channel, pfd.getStatSize());
    }

    @Override
    public long size() {
        return size;
    }

    @Override
    public int read(long position, byte[] dst, int length) throws IOException {
        if (!channel.isOpen()) {
            throw new IOException("closed");
        }
        ByteBuffer buf = ByteBuffer.wrap(dst, 0, length);
        return channel.read(buf, position);
    }

    @Override
    public void close() {
        try {
            channel.close();
        } catch (IOException ignored) {
        }
        try {
            pfd.close();
        } catch (IOException ignored) {
        }
    }
}
