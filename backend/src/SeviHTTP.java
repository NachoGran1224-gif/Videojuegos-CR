import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

//Servidor HTTP nativo en Java (sin Jakarta) que atiende la API REST y los archivos del frontend para conectarlos con el backend
public class SeviHTTP {

    //Puerto donde se encuentra el servidor local (http://localhost:8080)
    private static final int PUERTO = 8080;
    //Instancia compartida del DAO de productos para atender las operaciones del catálogo
    private static final ProdDAO prodDAO = new ProdDAO();

    // Configura las rutas (endpoints) del servidor y arranca la escucha en el puerto 8080
    public static void main(String[] args) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(PUERTO), 0);

        // Ruta de la API para productos (GET, POST, PUT, DELETE)
        server.createContext("/api/productos", SeviHTTP::manejarProductos);

        // Ruta de la API para pedidos (GET, POST)
        server.createContext("/api/pedidos", SeviHTTP::manejarPedidos);

        //Descarga del reporte de pedidos en formato CSV compatible con Excel
        server.createContext("/api/pedidos/exportar", SeviHTTP::exportarPedidosExcel);

        //Subida de imágenes de productos a la carpeta frontend/imagenes
        server.createContext("/api/upload", SeviHTTP::subirImagen);

        //Endpoints de registro, inicio de sesión, consulta y cierre de sesión
        server.createContext("/api/sesion/registro", SeviHTTP::registrarUsuario);
        server.createContext("/api/sesion/login", SeviHTTP::iniciarSesion);
        server.createContext("/api/sesion", SeviHTTP::consultarSesion);
        server.createContext("/api/sesion/logout", SeviHTTP::cerrarSesion);

        //Ruta para servir los archivos estáticos de la carpeta frontend
        server.createContext("/", SeviHTTP::manejarArchivosEstaticos);

        server.setExecutor(null);
        server.start();
        System.out.println("Servidor de Videojuegos CR corriendo en: http://localhost:" + PUERTO);
    }

    //Atiende GET, POST, PUT y DELETE para productos y responde preflight OPTIONS (CORS)
    private static void manejarProductos(HttpExchange exchange) throws IOException {
        //Cabeceras CORS por si abrimos el HTML desde Live Server en otro puerto
        exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        exchange.getResponseHeaders().add("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
        exchange.getResponseHeaders().add("Access-Control-Allow-Headers", "Content-Type");

        String metodo = exchange.getRequestMethod();

        if ("OPTIONS".equalsIgnoreCase(metodo)) {
            exchange.sendResponseHeaders(204, -1);
            return;
        }

        try {
            if ("GET".equalsIgnoreCase(metodo)) {
                //Lista todos los productos y los devuelve serializados en JSON
                List<Prod> lista = prodDAO.listarProductos();
                String json = convertirListaAJson(lista);
                enviarRespuesta(exchange, 200, json, "application/json; charset=UTF-8");

            } else if ("POST".equalsIgnoreCase(metodo)) {
                //Lee y parsea el cuerpo de la petición para crear un producto nuevo
                String body = leerCuerpo(exchange.getRequestBody());
                Map<String, String> datos = parsearDatos(body);

                Prod nuevo = new Prod();
                nuevo.setNombre(datos.getOrDefault("nombre", ""));
                nuevo.setDescripcion(datos.getOrDefault("descripcion", ""));
                nuevo.setPrecio(Double.parseDouble(datos.getOrDefault("precio", "0")));
                nuevo.setStock(Integer.parseInt(datos.getOrDefault("stock", "0")));
                nuevo.setImagen(datos.getOrDefault("imagen", "default.jpg"));
                nuevo.setCategoriaId(Integer.parseInt(datos.getOrDefault("categoriaId", "1")));

                boolean ok = prodDAO.agregarProducto(nuevo);
                enviarRespuesta(exchange, ok ? 201 : 400, "{\"ok\":" + ok + "}", "application/json; charset=UTF-8");

            } else if ("PUT".equalsIgnoreCase(metodo)) {
                //Actualiza un producto existente a partir de su ID y campos recibidos
                String body = leerCuerpo(exchange.getRequestBody());
                Map<String, String> datos = parsearDatos(body);

                Prod editado = new Prod();
                editado.setId(Integer.parseInt(datos.get("id")));
                editado.setNombre(datos.getOrDefault("nombre", ""));
                editado.setDescripcion(datos.getOrDefault("descripcion", ""));
                editado.setPrecio(Double.parseDouble(datos.getOrDefault("precio", "0")));
                editado.setStock(Integer.parseInt(datos.getOrDefault("stock", "0")));
                editado.setImagen(datos.getOrDefault("imagen", "default.jpg"));
                editado.setCategoriaId(Integer.parseInt(datos.getOrDefault("categoriaId", "1")));

                boolean ok = prodDAO.actualizarProducto(editado);
                enviarRespuesta(exchange, ok ? 200 : 400, "{\"ok\":" + ok + "}", "application/json; charset=UTF-8");

            } else if ("DELETE".equalsIgnoreCase(metodo)) {
                //Lee el parámetro ?id=... de la URL y elimina el producto que le corresponde ese id
                String query = exchange.getRequestURI().getQuery();
                Map<String, String> params = parsearDatos(query != null ? query : "");
                int id = Integer.parseInt(params.get("id"));

                boolean ok = prodDAO.eliminarProducto(id);
                enviarRespuesta(exchange, ok ? 200 : 400, "{\"ok\":" + ok + "}", "application/json; charset=UTF-8");

            } else {
                enviarRespuesta(exchange, 405, "{\"error\":\"Método no permitido\"}", "application/json; charset=UTF-8");
            }
        } catch (SQLException | NumberFormatException e) {
            e.printStackTrace();
            enviarRespuesta(exchange, 500, "{\"error\":\"" + escaparJson(e.getMessage()) + "\"}", "application/json; charset=UTF-8");
        }
    }

    //Atiende GET (listar historial de pedidos) y POST (registrar un nuevo pedido en MySQL)
    private static void manejarPedidos(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        exchange.getResponseHeaders().add("Access-Control-Allow-Methods", "POST, OPTIONS");
        exchange.getResponseHeaders().add("Access-Control-Allow-Headers", "Content-Type");

        String metodo = exchange.getRequestMethod();
        if ("OPTIONS".equalsIgnoreCase(metodo)) {
        exchange.sendResponseHeaders(204, -1);
        return;
        }

        //Consulta el historial de pedidos desde PedidoDAO
        if ("GET".equalsIgnoreCase(metodo)) {
            try (Connection conn = conexionDB.conectar()) {
                List<PedidoDAO.ResumenPedido> pedidos = PedidoDAO.listarPedidos(conn);
                String json = serializarListaPedidosJson(pedidos);
                enviarRespuesta(exchange, 200, json, "application/json; charset=UTF-8");
            } catch (SQLException e) {
                e.printStackTrace();
                String msg = escaparJson(e.getMessage());
                enviarRespuesta(exchange, 500, "{\"ok\":false,\"error\":\"" + msg + "\"}", "application/json; charset=UTF-8");
            }
            return;
        }
        //Cualquier método distinto de GET o POST se rechaza con 405
        if (!"POST".equalsIgnoreCase(metodo)) {
        enviarRespuesta(exchange, 405, "{\"error\":\"Método no permitido\"}", "application/json; charset=UTF-8");
        return;
        }

        //Se leen los datos del pedido, valida ítems/total, resuelve cliente y crea el pedido
        try {
            String body = leerCuerpo(exchange.getRequestBody());
            Map<String, String> datos = parsearDatos(body);

            int idCliente = Integer.parseInt(datos.getOrDefault("idCliente", "1"));
            double total = Double.parseDouble(datos.getOrDefault("total", "0"));
            String itemsRaw = datos.getOrDefault("items", "");
            String nombreCliente = datos.getOrDefault("clienteNombre", datos.getOrDefault("usuario", "")).trim();

            List<PedidoDAO.ItemPedido> items = parsearItemsPedido(itemsRaw);
            //Validación de que debe existir al menos un producto y un monto mayor a cero
            if (items.isEmpty() || total <= 0) {
                enviarRespuesta(exchange, 400, "{\"ok\":false,\"error\":\"El pedido no tiene productos válidos\"}", "application/json; charset=UTF-8");
                return;
            }

           int idPedido;
            try (Connection conn = conexionDB.conectar()) {
                //Resuelve o crea el cliente según el nombre enviado antes de insertar el pedido
                int idClienteResuelto = PedidoDAO.resolverIdClientePorNombre(conn, nombreCliente, idCliente);
                idPedido = PedidoDAO.crearPedido(conn, idClienteResuelto, total, items);
            }

            String jsonOk = "{\"ok\":true,\"idPedido\":" + idPedido + "}";
            enviarRespuesta(exchange, 201, jsonOk, "application/json; charset=UTF-8");

        } catch (SQLException | NumberFormatException e) {
            e.printStackTrace();
            String msg = escaparJson(e.getMessage());
            enviarRespuesta(exchange, 400, "{\"ok\":false,\"error\":\"" + msg + "\"}", "application/json; charset=UTF-8");
        }
    }

    //Convierte el texto codificado de ítems ("id:cant:precio|id2:cant2:precio2") en objetos ItemPedido
    private static List<PedidoDAO.ItemPedido> parsearItemsPedido(String itemsRaw) {
        List<PedidoDAO.ItemPedido> lista = new java.util.ArrayList<>();
        if (itemsRaw == null || itemsRaw.isBlank()) {
            return lista;
        }
        String[] bloques = itemsRaw.split("\\|");
        for (String bloque : bloques) {
            String[] partes = bloque.split(":");
            if (partes.length == 3) {
                int idProducto = Integer.parseInt(partes[0].trim());
                int cantidad = Integer.parseInt(partes[1].trim());
                double precioUnitario = Double.parseDouble(partes[2].trim());
                lista.add(new PedidoDAO.ItemPedido(idProducto, cantidad, precioUnitario));
            }
        }
        return lista;
    }

    //Sirve archivos estáticos desde la carpeta "frontend" (por defecto index.html en "/")
    private static void manejarArchivosEstaticos(HttpExchange exchange) throws IOException {
        String rutaSolicitada = exchange.getRequestURI().getPath();
        if (rutaSolicitada.equals("/")) {
            rutaSolicitada = "/index.html";
        }

        File archivo = new File("frontend" + rutaSolicitada);
        if (archivo.exists() && !archivo.isDirectory()) {
            String tipoContenido = obtenerMimeType(archivo.getName());
            byte[] bytes = Files.readAllBytes(archivo.toPath());
            exchange.getResponseHeaders().add("Content-Type", tipoContenido);
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        } else {
            String noEncontrado = "404 - Archivo no encontrado: " + rutaSolicitada;
            enviarRespuesta(exchange, 404, noEncontrado, "text/plain; charset=UTF-8");
        }
    }

    //Utilidades para JSON

    private static String convertirListaAJson(List<Prod> lista) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < lista.size(); i++) {
            Prod p = lista.get(i);
            sb.append("{")
              .append("\"id\":").append(p.getId()).append(",")
              .append("\"nombre\":\"").append(escaparJson(p.getNombre())).append("\",")
              .append("\"descripcion\":\"").append(escaparJson(p.getDescripcion())).append("\",")
              .append("\"precio\":").append(p.getPrecio()).append(",")
              .append("\"stock\":").append(p.getStock()).append(",")
              .append("\"imagen\":\"").append(escaparJson(p.getImagen())).append("\",")
              .append("\"categoriaId\":").append(p.getCategoriaId()).append(",")
              .append("\"categoriaNombre\":\"").append(escaparJson(p.getCategoriaNombre())).append("\"")
              .append("}");
            if (i < lista.size() - 1) sb.append(",");
        }
        sb.append("]");
        return sb.toString();
    }

    private static String escaparJson(String texto) {
        if (texto == null) return "";
        return texto.replace("\\", "\\\\")
                    .replace("\"", "\\\"")
                    .replace("\n", "\\n")
                    .replace("\r", "\\r");
    }

    //Lee el flujo de entrada completo de una petición HTTP como texto UTF-8
    private static String leerCuerpo(InputStream is) throws IOException {
        return new String(is.readAllBytes(), StandardCharsets.UTF_8);
    }

    //Convierte un cuerpo en formato JSON simple o query/form ("a=1&b=2") en un mapa clave-valor
    private static Map<String, String> parsearDatos(String cuerpo) {
        Map<String, String> mapa = new HashMap<>();
        if (cuerpo == null || cuerpo.isBlank()) return mapa;

        cuerpo = cuerpo.trim();
        if (cuerpo.startsWith("{") && cuerpo.endsWith("}")) {
            cuerpo = cuerpo.substring(1, cuerpo.length() - 1);
            String[] pares = cuerpo.split(",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)");
            for (String par : pares) {
                String[] kv = par.split(":", 2);
                if (kv.length == 2) {
                    String k = kv[0].trim().replaceAll("^\"|\"$", "");
                    String v = kv[1].trim().replaceAll("^\"|\"$", "");
                    mapa.put(k, v);
                }
            }
        } else {
            for (String par : cuerpo.split("&")) {
                String[] kv = par.split("=", 2);
                if (kv.length == 2) {
                    String k = URLDecoder.decode(kv[0], StandardCharsets.UTF_8);
                    String v = URLDecoder.decode(kv[1], StandardCharsets.UTF_8);
                    mapa.put(k, v);
                }
            }
        }
        return mapa;
    }

    //Envía el código de estado HTTP, el Content-Type y el cuerpo en bytes UTF-8
    private static void enviarRespuesta(HttpExchange exchange, int codigo, String respuesta, String contentType) throws IOException {
        byte[] bytes = respuesta.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", contentType);
        exchange.sendResponseHeaders(codigo, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    //Determina el tipo MIME según la extensión del archivo estático servido
    private static String obtenerMimeType(String nombreArchivo) {
        String lower = nombreArchivo.toLowerCase();
        if (lower.endsWith(".html")) return "text/html; charset=UTF-8";
        if (lower.endsWith(".css")) return "text/css; charset=UTF-8";
        if (lower.endsWith(".js")) return "application/javascript; charset=UTF-8";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".webp")) return "image/webp";
        return "application/octet-stream";
    }

    //Convierte la lista de resúmenes de pedidos (ResumenPedido) a JSON para el historial
    private static String serializarListaPedidosJson(List<PedidoDAO.ResumenPedido> pedidos) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < pedidos.size(); i++) {
            if (i > 0) sb.append(",");
            PedidoDAO.ResumenPedido p = pedidos.get(i);
            sb.append("{")
              .append("\"idPedido\":").append(p.idPedido).append(",")
              .append("\"idCliente\":").append(p.idCliente).append(",")
              .append("\"clienteNombre\":\"").append(escaparJson(p.clienteNombre != null ? p.clienteNombre : "")).append("\",")
              .append("\"total\":").append(p.total).append(",")
              .append("\"fechaPedido\":\"").append(escaparJson(p.fechaPedido != null ? p.fechaPedido : "")).append("\"")
              .append("}");
        }
        sb.append("]");
        return sb.toString();
    }

    //Genera y descarga un archivo CSV separado por punto y coma
    private static void exportarPedidosExcel(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            enviarRespuesta(exchange, 405, "{\"error\":\"Método no permitido\"}", "application/json; charset=UTF-8");
            return;
        }

        try (Connection conn = conexionDB.conectar()) {
            List<PedidoDAO.ResumenPedido> pedidos = PedidoDAO.listarPedidos(conn);

            StringBuilder csv = new StringBuilder();
            csv.append('\uFEFF');
            csv.append("sep=;\r\n");
            csv.append("ID Pedido;ID Cliente;Cliente;Fecha y Hora;Total (CRC)\r\n");

            for (PedidoDAO.ResumenPedido p : pedidos) {
                String cliente = (p.clienteNombre != null ? p.clienteNombre : "").replace("\"", "\"\"");
                String fecha = (p.fechaPedido != null ? p.fechaPedido : "").replaceAll("\\.\\d+$", "").replace("\"", "\"\"");
                csv.append(p.idPedido).append(";")
                   .append(p.idCliente).append(";")
                   .append(cliente).append(";")
                   .append(fecha).append(";")
                   .append(String.format(java.util.Locale.forLanguageTag("es-CR"), "%.2f", p.total))
                   .append("\r\n");
            }

            byte[] bytes = csv.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/csv; charset=UTF-8");
            exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"reporte_pedidos_videojuegos_cr.csv\"");
            exchange.sendResponseHeaders(200, bytes.length);
            try (java.io.OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        } catch (SQLException e) {
            e.printStackTrace();
            String msg = escaparJson(e.getMessage());
            enviarRespuesta(exchange, 500, "{\"ok\":false,\"error\":\"" + msg + "\"}", "application/json; charset=UTF-8");
        }
    }

    //Recibe una imagen JPG/PNG, valida el tamaño, extensión y firma mágica, y la guarda en frontend/imagenes para que quede dentro del sistema y pueda aparecer en la interfaz
    private static void subirImagen(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
            exchange.getResponseHeaders().add("Access-Control-Allow-Methods", "POST, OPTIONS");
            exchange.getResponseHeaders().add("Access-Control-Allow-Headers", "Content-Type, X-File-Name");
            exchange.sendResponseHeaders(204, -1);
            return;
        }
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            enviarRespuesta(exchange, 405, "{\"ok\":false,\"error\":\"Método no permitido\"}", "application/json; charset=UTF-8");
            return;
        }

        final long MAX_BYTES = 2L * 1024L * 1024L; // limite de 2 MB de imagenes
        String rawName = exchange.getRequestHeaders().getFirst("X-File-Name");
        if (rawName == null || rawName.isBlank()) {
            enviarRespuesta(exchange, 400, "{\"ok\":false,\"error\":\"Falta el nombre del archivo (X-File-Name)\"}", "application/json; charset=UTF-8");
            return;
        }

        //Sanitiza el nombre del archivo para evitar rutas peligrosas o caracteres extraños
        String cleanName = java.nio.file.Paths.get(rawName).getFileName().toString()
                .replaceAll("[^a-zA-Z0-9._-]", "_");
        String lowerName = cleanName.toLowerCase(java.util.Locale.ROOT);
        boolean esJpg = lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg");
        boolean esPng = lowerName.endsWith(".png");

        if (!esJpg && !esPng) {
            enviarRespuesta(exchange, 400, "{\"ok\":false,\"error\":\"Tipo de archivo no permitido. Solo se aceptan JPG, JPEG o PNG\"}", "application/json; charset=UTF-8");
            return;
        }

        //Lee los bytes verificando que no excedan los 2 MB
        byte[] datos;
        try (InputStream in = exchange.getRequestBody();
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            long totalLeido = 0;
            int leidos;
            while ((leidos = in.read(buffer)) != -1) {
                totalLeido += leidos;
                if (totalLeido > MAX_BYTES) {
                    enviarRespuesta(exchange, 413, "{\"ok\":false,\"error\":\"El archivo supera el tamaño máximo permitido de 2 MB\"}", "application/json; charset=UTF-8");
                    return;
                }
                out.write(buffer, 0, leidos);
            }
            datos = out.toByteArray();
        }

        if (datos.length == 0) {
            enviarRespuesta(exchange, 400, "{\"ok\":false,\"error\":\"El archivo está vacío\"}", "application/json; charset=UTF-8");
            return;
        }

        //Verifica los primeros bytes ("magic bytes") para confirmar que realmente es JPG o PNG (interesante idea que me recomendo la IA)
        boolean firmaJpg = datos.length >= 3
                && (datos[0] & 0xFF) == 0xFF
                && (datos[1] & 0xFF) == 0xD8
                && (datos[2] & 0xFF) == 0xFF;
        boolean firmaPng = datos.length >= 8
                && (datos[0] & 0xFF) == 0x89
                && datos[1] == 0x50
                && datos[2] == 0x4E
                && datos[3] == 0x47;

        if ((esJpg && !firmaJpg) || (esPng && !firmaPng)) {
            enviarRespuesta(exchange, 400, "{\"ok\":false,\"error\":\"El contenido del archivo no coincide con una imagen JPG o PNG válida\"}", "application/json; charset=UTF-8");
            return;
        }

        java.nio.file.Path carpetaImagenes = java.nio.file.Paths.get("frontend", "imagenes");
        Files.createDirectories(carpetaImagenes);
        java.nio.file.Path destino = carpetaImagenes.resolve(cleanName).normalize();
        if (!destino.startsWith(carpetaImagenes.normalize())) {
            enviarRespuesta(exchange, 400, "{\"ok\":false,\"error\":\"Ruta de archivo inválida\"}", "application/json; charset=UTF-8");
            return;
        }

        Files.write(destino, datos);
        String json = "{\"ok\":true,\"archivo\":\"" + escaparJson(cleanName) + "\",\"ruta\":\"imagenes/" + escaparJson(cleanName) + "\",\"tamanoBytes\":" + datos.length + "}";
        enviarRespuesta(exchange, 200, json, "application/json; charset=UTF-8");
    }

    //Gestión de sesión y cuentas en memoria

    //Guarda el usuario y su rol ("admin" o "usuario") para cada sesión activa
    private static final class DatosSesion {
        final String usuario;
        final String rol;

        DatosSesion(String usuario, String rol) {
            this.usuario = usuario;
            this.rol = rol;
        }
    }

    //Mapa concurrente en memoria con cuentas registradas (usuario en minúscula -> rol)
    private static final java.util.concurrent.ConcurrentHashMap<String, String> CUENTAS_REGISTRADAS =
            new java.util.concurrent.ConcurrentHashMap<>();

    //Mapa concurrente en memoria con sesiones activas (token UUID -> DatosSesion)
    private static final java.util.concurrent.ConcurrentHashMap<String, DatosSesion> SESIONES_ACTIVAS =
            new java.util.concurrent.ConcurrentHashMap<>();

    //Extrae el valor de la cookie VJCR_SESSION desde la cabecera Cookie de la petición
    private static String obtenerTokenSesion(HttpExchange exchange) {
        List<String> cookies = exchange.getRequestHeaders().get("Cookie");
        if (cookies == null) return null;
        for (String header : cookies) {
            for (String parte : header.split(";")) {
                String p = parte.trim();
                if (p.startsWith("VJCR_SESSION=")) {
                    return p.substring("VJCR_SESSION=".length()).trim();
                }
            }
        }
        return null;
    }

    //Obtiene los datos de la sesión actual si la cookie existe y sigue activa en memoria
    private static DatosSesion obtenerSesionActiva(HttpExchange exchange) {
        String token = obtenerTokenSesion(exchange);
        return (token != null) ? SESIONES_ACTIVAS.get(token) : null;
    }

    //Extrae de forma sencilla un campo string ("campo": "valor") de un cuerpo JSON
    private static String extraerCampoJson(String body, String campo) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\"" + campo + "\"\\s*:\\s*\"([^\"]+)\"")
                .matcher(body);
        return m.find() ? m.group(1).trim() : "";
    }

    //Registra un usuario nuevo, crea su token de sesión y envía la cookie VJCR_SESSION
    private static void registrarUsuario(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            enviarRespuesta(exchange, 405, "{\"ok\":false,\"error\":\"Método no permitido\"}", "application/json; charset=UTF-8");
            return;
        }

        String body = new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim();
        String usuario = extraerCampoJson(body, "usuario");
        String rolSolicitado = extraerCampoJson(body, "rol").toLowerCase(java.util.Locale.ROOT);

        if (usuario.isEmpty()) {
            enviarRespuesta(exchange, 400, "{\"ok\":false,\"error\":\"Debes indicar un nombre de usuario para registrarte\"}", "application/json; charset=UTF-8");
            return;
        }

        String clave = usuario.toLowerCase(java.util.Locale.ROOT);
        if (CUENTAS_REGISTRADAS.containsKey(clave)) {
            enviarRespuesta(exchange, 409, "{\"ok\":false,\"error\":\"Ese nombre de usuario ya está registrado\"}", "application/json; charset=UTF-8");
            return;
        }

        String rol = "admin".equals(rolSolicitado) ? "admin" : "usuario";
        CUENTAS_REGISTRADAS.put(clave, rol);

        String token = java.util.UUID.randomUUID().toString();
        SESIONES_ACTIVAS.put(token, new DatosSesion(usuario, rol));
        exchange.getResponseHeaders().add("Set-Cookie", "VJCR_SESSION=" + token + "; Path=/; HttpOnly; SameSite=Lax");

        String json = "{\"ok\":true,\"activa\":true,\"usuario\":\"" + escaparJson(usuario) + "\",\"rol\":\"" + escaparJson(rol) + "\"}";
        enviarRespuesta(exchange, 200, json, "application/json; charset=UTF-8");
    }

    //Valida que el usuario exista, genera un nuevo token de sesión y asigna la cookie
    private static void iniciarSesion(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            enviarRespuesta(exchange, 405, "{\"ok\":false,\"error\":\"Método no permitido\"}", "application/json; charset=UTF-8");
            return;
        }

        String body = new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim();
        String usuario = extraerCampoJson(body, "usuario");
        if (usuario.isEmpty() && !body.isBlank() && !body.startsWith("{")) {
            usuario = body.trim();
        }

        if (usuario.isEmpty()) {
            enviarRespuesta(exchange, 400, "{\"ok\":false,\"error\":\"Debes indicar tu nombre de usuario\"}", "application/json; charset=UTF-8");
            return;
        }

        String rol = CUENTAS_REGISTRADAS.get(usuario.toLowerCase(java.util.Locale.ROOT));
        if (rol == null) {
            enviarRespuesta(exchange, 401, "{\"ok\":false,\"error\":\"Usuario no encontrado. Regístrate primero en la pestaña Registrarse\"}", "application/json; charset=UTF-8");
            return;
        }

        String token = java.util.UUID.randomUUID().toString();
        SESIONES_ACTIVAS.put(token, new DatosSesion(usuario, rol));
        exchange.getResponseHeaders().add("Set-Cookie", "VJCR_SESSION=" + token + "; Path=/; HttpOnly; SameSite=Lax");

        String json = "{\"ok\":true,\"activa\":true,\"usuario\":\"" + escaparJson(usuario) + "\",\"rol\":\"" + escaparJson(rol) + "\"}";
        enviarRespuesta(exchange, 200, json, "application/json; charset=UTF-8");
    }

    //Devuelve si hay una sesión activa y qué usuario/rol está autenticado
    private static void consultarSesion(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            enviarRespuesta(exchange, 405, "{\"ok\":false,\"error\":\"Método no permitido\"}", "application/json; charset=UTF-8");
            return;
        }

        DatosSesion sesion = obtenerSesionActiva(exchange);
        if (sesion == null) {
            enviarRespuesta(exchange, 200, "{\"ok\":true,\"activa\":false,\"usuario\":null,\"rol\":null}", "application/json; charset=UTF-8");
        } else {
            String json = "{\"ok\":true,\"activa\":true,\"usuario\":\"" + escaparJson(sesion.usuario) + "\",\"rol\":\"" + escaparJson(sesion.rol) + "\"}";
            enviarRespuesta(exchange, 200, json, "application/json; charset=UTF-8");
        }
    }

    //Elimina el token de sesión activo y expira la cookie VJCR_SESSION en el navegador
    private static void cerrarSesion(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            enviarRespuesta(exchange, 405, "{\"ok\":false,\"error\":\"Método no permitido\"}", "application/json; charset=UTF-8");
            return;
        }

        String token = obtenerTokenSesion(exchange);
        if (token != null) {
            SESIONES_ACTIVAS.remove(token);
        }
        exchange.getResponseHeaders().add("Set-Cookie", "VJCR_SESSION=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax");
        enviarRespuesta(exchange, 200, "{\"ok\":true,\"activa\":false,\"usuario\":null,\"rol\":null}", "application/json; charset=UTF-8");
    }
}