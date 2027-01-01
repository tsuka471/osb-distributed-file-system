package dfs.client;

import dfs.protocol.AccessMode;

import java.net.InetSocketAddress;
import java.util.UUID;

/**
 * open したファイルのハンドル（引換券）。
 * 接続先、パス、アクセスモード、ローカルキャッシュ、現在位置、開閉状態を持つ。
 *
 * <p>状態を変えるのは {@link DfsClient} だけ。利用者は読み取り用のメソッドだけ使える。
 * ハンドルごとに独立しているので、同じファイルを2回 open すると別々のキャッシュと位置を持つ。</p>
 *
 * <p>取得時の保存版は、変更を書き戻すときにサーバの保存版と比較する。</p>
 */
public final class RemoteFileHandle {

    private final String siteName;
    private final InetSocketAddress address;
    private final String path;
    private final AccessMode mode;
    final UUID version;
    final FileCache cache;

    /** ファイル上の現在位置（バイト）。read と write で共有する。 */
    long position;
    boolean open = true;

    RemoteFileHandle(String siteName, InetSocketAddress address, String path, AccessMode mode,
                     UUID version, FileCache cache) {
        this.siteName = siteName;
        this.address = address;
        this.path = path;
        this.mode = mode;
        this.version = version;
        this.cache = cache;
    }

    public String siteName() {
        return siteName;
    }

    InetSocketAddress address() {
        return address;
    }

    public String path() {
        return path;
    }

    public AccessMode mode() {
        return mode;
    }

    public synchronized long position() {
        return position;
    }

    public synchronized boolean isOpen() {
        return open;
    }

    /** write で変更されていて、まだ書き戻していないか。 */
    public synchronized boolean isDirty() {
        return cache.isDirty();
    }

    /** キャッシュ上のファイルの長さ。 */
    public synchronized long size() {
        return cache.size();
    }

    /**
     * 読み取り可能なハンドルのキャッシュのコピーを返す。現在位置は変えない。
     *
     * @throws DfsException ハンドルが閉じているか、書き込み専用の場合
     */
    public synchronized byte[] cachedContents() throws DfsException {
        if (!open) {
            throw new DfsException(DfsException.Kind.INVALID_HANDLE, "handle is already closed: " + path);
        }
        if (!mode.canRead()) {
            throw new DfsException(DfsException.Kind.ACCESS_MODE_VIOLATION,
                    "cannot read: " + path + " was opened " + mode);
        }
        return cache.contents();
    }

    @Override
    public String toString() {
        return "RemoteFileHandle[" + siteName + " " + path + " " + mode + (open ? "" : " closed") + "]";
    }
}
