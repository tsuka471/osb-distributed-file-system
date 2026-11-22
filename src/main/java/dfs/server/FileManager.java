package dfs.server;

import dfs.protocol.MessageCodec;
import dfs.protocol.ProtocolException;
import dfs.protocol.ResultCode;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/**
 * 保存ルート内のパス解決、OSのファイルの読込、一時ファイル経由の書込と置換を担当する。
 */
public class FileManager {

    /** 一時ファイルの名前の先頭。クライアントからはこの名前のファイルを扱わせない。 */
    static final String TEMP_PREFIX = ".dfs-";

    private final Path root;
    private final Path realRoot;

    /** @param root 保存ルート（なければ作る） */
    public FileManager(Path root) throws IOException {
        Files.createDirectories(root);
        this.root = root.toAbsolutePath().normalize();
        this.realRoot = this.root.toRealPath();
    }

    public Path root() {
        return root;
    }

    /**
     * クライアントが指定したパスを、保存ルートからの相対パス（ファイルを表すキー）に揃える。
     * <ul>
     *   <li>区切りは "/" に統一し、先頭の "/" は保存ルートからの相対として扱う</li>
     *   <li>"." と空の区切りは取り除く（"a//./b.txt" → "a/b.txt"）</li>
     *   <li>".."、NUL文字、ドライブ指定（"C:"）、一時ファイル名は拒否する</li>
     * </ul>
     */
    public String toKey(String requested) throws ProtocolException {
        if (requested == null || requested.isBlank()) {
            throw new ProtocolException(ResultCode.INVALID_PATH, "path is empty");
        }
        if (requested.indexOf('\0') >= 0) {
            throw new ProtocolException(ResultCode.INVALID_PATH, "path contains NUL");
        }
        String p = requested.replace('\\', '/');
        if (p.matches("^[A-Za-z]:.*")) {
            throw new ProtocolException(ResultCode.INVALID_PATH, "drive letters are not allowed: " + requested);
        }
        StringBuilder key = new StringBuilder();
        for (String segment : p.split("/")) {
            if (segment.isEmpty() || segment.equals(".")) {
                continue;
            }
            if (segment.equals("..")) {
                throw new ProtocolException(ResultCode.INVALID_PATH, "'..' is not allowed: " + requested);
            }
            if (segment.startsWith(TEMP_PREFIX)) {
                throw new ProtocolException(ResultCode.INVALID_PATH, "reserved file name: " + segment);
            }
            if (key.length() > 0) {
                key.append('/');
            }
            key.append(segment);
        }
        if (key.length() == 0) {
            throw new ProtocolException(ResultCode.INVALID_PATH, "invalid path: " + requested);
        }
        return key.toString();
    }

    /** キーを実際のパスに解決し、シンボリックリンクを含めて保存ルート内に収まることを確認する。 */
    private Path resolve(String key) throws ProtocolException {
        Path target = root.resolve(key).normalize();
        if (!target.startsWith(root)) {
            throw new ProtocolException(ResultCode.INVALID_PATH, "outside storage root: " + key);
        }
        try {
            Path parent = target.getParent();
            if (parent != null && Files.exists(parent) && !parent.toRealPath().startsWith(realRoot)) {
                throw new ProtocolException(ResultCode.INVALID_PATH, "outside storage root: " + key);
            }
            if (Files.isSymbolicLink(target) && Files.exists(target)
                    && !target.toRealPath().startsWith(realRoot)) {
                throw new ProtocolException(ResultCode.INVALID_PATH, "outside storage root: " + key);
            }
        } catch (ProtocolException e) {
            throw e;
        } catch (IOException e) {
            throw new ProtocolException(ResultCode.INVALID_PATH, "cannot resolve path: " + key);
        }
        return target;
    }

    public boolean exists(String key) throws ProtocolException {
        return Files.isRegularFile(resolve(key));
    }

    /** ファイル全体を読む。存在しなければ FILE_NOT_FOUND、上限超過なら FILE_TOO_LARGE。 */
    public byte[] read(String key) throws IOException {
        Path path = resolve(key);
        if (!Files.isRegularFile(path)) {
            throw new ProtocolException(ResultCode.FILE_NOT_FOUND, "file not found: " + key);
        }
        try {
            long size = Files.size(path);
            if (size > MessageCodec.MAX_FILE_SIZE) {
                throw new ProtocolException(ResultCode.FILE_TOO_LARGE, "file too large: " + size + " bytes");
            }
            return Files.readAllBytes(path);
        } catch (NoSuchFileException e) {
            throw new ProtocolException(ResultCode.FILE_NOT_FOUND, "file not found: " + key);
        }
    }

    /**
     * ファイル全体を置き換える。同じディレクトリに一時ファイルを作って全内容を書き、置換する。
     * 書込の途中で失敗しても既存のファイルは壊れない。
     */
    public void write(String key, byte[] data) throws IOException {
        Path target = resolve(key);
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(target)) {
            throw new ProtocolException(ResultCode.INVALID_PATH, "not a regular file: " + key);
        }
        Path dir = target.getParent();
        Files.createDirectories(dir);
        Path temp = Files.createTempFile(dir, TEMP_PREFIX, ".tmp");
        try {
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING)) {
                ByteBuffer buffer = ByteBuffer.wrap(data);
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
                channel.force(true);
            }
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
