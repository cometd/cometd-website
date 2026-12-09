import com.sun.net.httpserver.SimpleFileServer;
import java.net.InetSocketAddress;
import java.nio.file.Path;

class Preview {
    public static void main(String[] args) {
        var root = Path.of(args[0]).toAbsolutePath().normalize();
        int port = Integer.parseInt(args[1]);
        var server = SimpleFileServer.createFileServer(new InetSocketAddress("127.0.0.1", port), root, SimpleFileServer.OutputLevel.INFO);
        server.start();
        System.out.println("CometD preview: http://127.0.0.1:" + port + "/");
    }
}
