import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.ArrayList;

public class PedidoDAO {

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

    public static class ResumenPedido {
        public int idPedido;
        public int idCliente;
        public String clienteNombre;
        public double total;
        public String fechaPedido;
    }

    public static int crearPedido(Connection conn, int idCliente, double total, List<ItemPedido> items) throws SQLException {
        String sqlPedido = "INSERT INTO pedidos (id_cliente, total) VALUES (?, ?)";
        String sqlStock = "UPDATE productos SET stock = stock - ? WHERE id_producto = ? AND stock >= ?";
        String sqlDetalle = "INSERT INTO detalle_pedido (id_pedido, id_producto, cantidad, precio_unitario) VALUES (?, ?, ?, ?)";

        try {
            conn.setAutoCommit(false);

            int idPedidoGenerado;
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

            for (ItemPedido item : items) {
                try (PreparedStatement psStock = conn.prepareStatement(sqlStock)) {
                    psStock.setInt(1, item.cantidad);
                    psStock.setInt(2, item.idProducto);
                    psStock.setInt(3, item.cantidad);
                    int filasActualizadas = psStock.executeUpdate();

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

            conn.commit();
            return idPedidoGenerado;

        } catch (SQLException e) {
            try {
                conn.rollback();
            } catch (SQLException rollbackEx) {
                e.addSuppressed(rollbackEx);
            }
            throw e;
        } finally {
            try {
                conn.setAutoCommit(true);
            } catch (SQLException autoCommitEx) {
                // Evita ocultar la excepción original si ocurre un fallo previo
            }
        }
    }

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

    public static int resolverIdClientePorNombre(Connection conn, String nombreCliente, int idClienteFallback) throws SQLException {
        if (nombreCliente == null || nombreCliente.isBlank()) {
            return idClienteFallback;
        }
        String limpio = nombreCliente.trim();

        String sqlBuscar = "SELECT id_cliente FROM clientes WHERE LOWER(nombre) = LOWER(?) LIMIT 1";
        try (PreparedStatement ps = conn.prepareStatement(sqlBuscar)) {
            ps.setString(1, limpio);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return rs.getInt("id_cliente");
                }
            }
        }

        String correoGenerado = limpio.toLowerCase().replaceAll("[^a-z0-9._-]", "") + "@videojuegoscr.local";
        if (correoGenerado.startsWith("@")) {
            correoGenerado = "cliente" + correoGenerado;
        }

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