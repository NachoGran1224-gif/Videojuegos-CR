import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.ArrayList;

//Clase PedidoDAO encargada de la persistencia de pedidos y resolución de clientes en MySQL
public class PedidoDAO {
    
    //Estructura auxiliar que representa cada videojuego comprado dentro de un pedido
    public static class ItemPedido {
        public int idProducto;
        public int cantidad;
        public double precioUnitario;

        public ItemPedido(int idProducto, int cantidad, double precioUnitario) {
            this.idProducto = idProducto;
            this.cantidad = cantidad;
            this.precioUnitario = precioUnitario;
        }
    }

    // Estructura auxiliar con los datos resumidos de un pedido para mostrar en el historial
    public static class ResumenPedido {
        public int idPedido;
        public int idCliente;
        public String clienteNombre;
        public double total;
        public String fechaPedido;
    }

    //Registra un pedido completo en una transacción: cabecera, descuento de stock y detalle
    public static int crearPedido(Connection conn, int idCliente, double total, List<ItemPedido> items) throws SQLException {
        String sqlPedido = "INSERT INTO pedidos (id_cliente, total) VALUES (?, ?)";
        String sqlStock = "UPDATE productos SET stock = stock - ? WHERE id_producto = ? AND stock >= ?";
        String sqlDetalle = "INSERT INTO detalle_pedido (id_pedido, id_producto, cantidad, precio_unitario) VALUES (?, ?, ?, ?)";

        try {
            //Desactivamos auto-commit para que todo el pedido se confirme o se cancele en bloque
            conn.setAutoCommit(false);

            int idPedidoGenerado;
            //Insertamos el pedido y recuperamos el id_pedido autoincremental generado por MySQL
            try (PreparedStatement psPedido = conn.prepareStatement(sqlPedido, Statement.RETURN_GENERATED_KEYS)) {
                psPedido.setInt(1, idCliente);
                psPedido.setDouble(2, total);
                psPedido.executeUpdate();

                try (ResultSet rs = psPedido.getGeneratedKeys()) {
                    if (!rs.next()) {
                        throw new SQLException("No se pudo obtener el ID del pedido creado.");
                    }
                    idPedidoGenerado = rs.getInt(1);
                }
            }

            //Por cada producto del pedido validamos y descontamos stock, luego guardamos el detalle
            for (ItemPedido item : items) {
                try (PreparedStatement psStock = conn.prepareStatement(sqlStock)) {
                    psStock.setInt(1, item.cantidad);
                    psStock.setInt(2, item.idProducto);
                    psStock.setInt(3, item.cantidad);
                    int filasActualizadas = psStock.executeUpdate();

                    //Si no se actualizó ninguna fila, es porque no había stock suficiente o el ID no existe
                    if (filasActualizadas == 0) {
                        throw new SQLException("Stock insuficiente o producto inexistente para ID: " + item.idProducto);
                    }
                }

                try (PreparedStatement psDetalle = conn.prepareStatement(sqlDetalle)) {
                    psDetalle.setInt(1, idPedidoGenerado);
                    psDetalle.setInt(2, item.idProducto);
                    psDetalle.setInt(3, item.cantidad);
                    psDetalle.setDouble(4, item.precioUnitario);
                    psDetalle.executeUpdate();
                }
            }

            //Si todo salió bien, confirmamos permanentemente la transacción en MySQL
            conn.commit();
            return idPedidoGenerado;

        } catch (SQLException e) {
            //Ante cualquier error SQL, revertimos todos los cambios parciales con rollback
            try {
                conn.rollback();
            } catch (SQLException rollbackEx) {
                e.addSuppressed(rollbackEx);
            }
            throw e;
        } finally {
            //Restauramos el modo auto-commit por defecto de la conexión
            try {
                conn.setAutoCommit(true);
            } catch (SQLException autoCommitEx) {
                //Evita ocultar la excepción original si ocurre un fallo previo
            }
        }
    }

    //Consulta todos los pedidos junto con el nombre del cliente, ordenados del más reciente al más viejo
    public static List<ResumenPedido> listarPedidos(Connection conn) throws SQLException {
        String sql = """
                SELECT p.id_pedido,
                       p.id_cliente,
                       COALESCE(c.nombre, CONCAT('Cliente #', p.id_cliente)) AS cliente_nombre,
                       p.total,
                       p.fecha_pedido
                FROM pedidos p
                LEFT JOIN clientes c ON p.id_cliente = c.id_cliente
                ORDER BY p.id_pedido DESC
                """;
        List<ResumenPedido> lista = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                ResumenPedido fila = new ResumenPedido();
                fila.idPedido = rs.getInt("id_pedido");
                fila.idCliente = rs.getInt("id_cliente");
                fila.clienteNombre = rs.getString("cliente_nombre");
                fila.total = rs.getDouble("total");
                fila.fechaPedido = String.valueOf(rs.getTimestamp("fecha_pedido"));
                lista.add(fila);
            }
        }
        return lista;
    }

    //Busca el cliente por nombre; si no existe, lo registra con correo y contraseña por defecto
    public static int resolverIdClientePorNombre(Connection conn, String nombreCliente, int idClienteFallback) throws SQLException {
        //Si no viene nombre válido, usamos el ID de respaldo recibido
        if (nombreCliente == null || nombreCliente.isBlank()) {
            return idClienteFallback;
        }
        String limpio = nombreCliente.trim();

        // Buscamos coincidencia exacta sin distinguir mayúsculas o minúsculas
        String sqlBuscar = "SELECT id_cliente FROM clientes WHERE LOWER(nombre) = LOWER(?) LIMIT 1";
        try (PreparedStatement ps = conn.prepareStatement(sqlBuscar)) {
            ps.setString(1, limpio);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return rs.getInt("id_cliente");
                }
            }
        }

        //Generamos un correo base limpio para cumplir con la restricción NOT NULL / UNIQUE de clientes
        String correoGenerado = limpio.toLowerCase().replaceAll("[^a-z0-9._-]", "") + "@videojuegoscr.local";
        if (correoGenerado.startsWith("@")) {
            correoGenerado = "cliente" + correoGenerado;
        }

        //Insertamos el cliente nuevo y devolvemos su id_cliente generado
        String sqlInsertar = "INSERT INTO clientes (nombre, correo, contrasena) VALUES (?, ?, ?)";
        try (PreparedStatement psInsert = conn.prepareStatement(sqlInsertar, Statement.RETURN_GENERATED_KEYS)) {
            psInsert.setString(1, limpio);
            psInsert.setString(2, correoGenerado);
            psInsert.setString(3, "cliente_auto");
            psInsert.executeUpdate();
            try (ResultSet rsKeys = psInsert.getGeneratedKeys()) {
                if (rsKeys.next()) {
                    return rsKeys.getInt(1);
                }
            }
        }
        return idClienteFallback;
    }

}