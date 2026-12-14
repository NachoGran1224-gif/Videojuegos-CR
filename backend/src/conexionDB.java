import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

//Clase encargada de abrir la conexión JDBC entre Java y la base de datos MySQL
public class conexionDB {
    //Cadena de conexión hacia MySQL 
    private static final String URL = "jdbc:mysql://localhost:3306/videojuegos_cr?useSSL=false&serverTimezone=UTC&allowPublicKeyRetrieval=true";

    //Usuario y contraseña configurados en MySQL para este entorno local
    private static final String USER = "root";
    private static final String PASSWORD = "Nachito1224"; 

    //Crea y devuelve una conexión activa a MySQL para usar en los DAOs
    public static Connection conectar() throws SQLException {
        try {
            //Carga explícitamente el controlador JDBC de MySQL Connector/J
            Class.forName("com.mysql.cj.jdbc.Driver");
            //Abre la conexión usando la URL, usuario y contraseña
            return DriverManager.getConnection(URL, USER, PASSWORD);
        } catch (ClassNotFoundException e) {
            //Si falta el .jar del conector, lanza un error SQL descriptivo
            throw new SQLException("No se encontró el driver JDBC de MySQL en backend/lib", e);
        }
    }

    //Método principal de prueba para verificar que la conexión a MySQL funciona de forma independiente
    public static void main(String[] args) {
        //try-with-resources cierra automáticamente la conexión al terminar la prueba
        try (Connection conn = conectar()) {
            if (conn != null) {
                System.out.println("Se hizo una conexion exitosa a MySQL (videojuegos_cr)");
            }
        } catch (SQLException e) {
            //Muestra en consola si hubo algún fallo de red, credenciales o servicio MySQL apagado
            System.err.println("Error al tratar de conectarse con MySQL: " + e.getMessage());
        }
    }
}