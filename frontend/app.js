//Endpoints del backend en Java (SeviHTTP) para consultar/modificar productos y gestionar pedidos
const API_URL = 'http://localhost:8080/api/productos';
const API_PEDIDOS_URL = 'http://localhost:8080/api/pedidos';

//Se carga el carrito guardado en el navegador
let carrito = JSON.parse(localStorage.getItem('carrito_videojuegos')) || [];
let productosCache = [];

//Al cargar el DOM, inicializamos el contador del carrito, catálogo, carrito e historial
document.addEventListener('DOMContentLoaded', () => {
    actualizarContador();
    cargarProductos();
    renderizarCarrito();
    cargarHistorialPedidos();
});

//CARRITO (persistencia en localStorage)

//Agrega una unidad del videojuego al carrito validando stock disponible y agotados
function agregarAlCarrito(id, nombre, precio, stockDisponible) {
    const existente = carrito.find(item => item.id === id);

    if (existente) {
        //Se evita superar el stock máximo disponible del producto
        if (existente.cantidad + 1 > stockDisponible) {
            alert(`No hay más stock disponible para "${nombre}" (Máximo: ${stockDisponible}).`);
            return;
        }
        existente.cantidad += 1;
    } else {
        //Verificar que haya al menos una unidad disponible antes de añadirlo
        if (stockDisponible <= 0) {
            alert(`"${nombre}" está agotado.`);
            return;
        }
        carrito.push({ id, nombre, precio: Number(precio), cantidad: 1 });
    }

    //Guarda el carrito en el navegador y actualiza contador y vista
    localStorage.setItem('carrito_videojuegos', JSON.stringify(carrito));
    actualizarContador();
    renderizarCarrito();
    alert(`"${nombre}" se ha agregado al carrito exitosamente.`);
}

//Calcula el total de unidades en el carrito y actualiza el indicador en el encabezado
function actualizarContador() {
    const contador = document.getElementById('contador-carrito');
    if (contador) {
        const totalUnidades = carrito.reduce((acc, item) => acc + (item.cantidad || 1), 0);
        contador.textContent = `Carrito (${totalUnidades})`;
    }
}

//CATÁLOGO Y ADMINISTRACIÓN DE PRODUCTOS (CRUD)

//Consultar productos (GET)
async function cargarProductos() {
    try {
        const respuesta = await fetch(API_URL);
        if (!respuesta.ok) throw new Error('Error al consultar la API');

        productosCache = await respuesta.json();

        //Renderiza las tarjetas del catálogo si estamos en index.html
        if (document.getElementById('contenedor-productos')) {
            renderizarCatalogo(productosCache);
        }

        //Renderiza la tabla de administración si estamos en admin.html
        if (document.getElementById('tabla-productos')) {
            renderizarTablaAdmin(productosCache);
        }
    } catch (error) {
        console.error('Error cargando productos:', error);
    }
}

//Dibuja las tarjetas de videojuegos en index.html con precio en colones y stock
function renderizarCatalogo(lista) {
    const contenedor = document.getElementById('contenedor-productos');
    if (!contenedor) return;

    contenedor.innerHTML = '';

    if (lista.length === 0) {
        contenedor.innerHTML = '<p>No hay videojuegos disponibles en este momento.</p>';
        return;
    }

    lista.forEach(juego => {
        //Formatea el precio al estándar de Costa Rica (₡ con dos decimales)
        const precioFormateado = Number(juego.precio).toLocaleString('es-CR', {
            minimumFractionDigits: 2,
            maximumFractionDigits: 2
        });

        //Resuelve la ruta de la imagen (URL externa, ruta relativa o nombre dentro de imagenes/)
        const rutaImagen = juego.imagen.startsWith('http') || juego.imagen.startsWith('imagenes/')
            ? juego.imagen
            : `imagenes/${juego.imagen}`;

        const card = document.createElement('div');
        card.className = 'card';
        card.setAttribute('data-categoria', juego.categoriaId);

        card.innerHTML = `
            <img src="${rutaImagen}" alt="${juego.nombre}" onerror="this.src='imagenes/cod.jpg'">
            <h3>${juego.nombre}</h3>
            <p class="descripcion">${juego.descripcion}</p>
            <p class="precio">₡${precioFormateado}</p>
            <p class="stock">Disponibles: ${juego.stock}</p>
          <button onclick="agregarAlCarrito(${juego.id}, '${juego.nombre.replace(/'/g, "\\'")}', ${juego.precio}, ${juego.stock})" ${juego.stock <= 0 ? 'disabled' : ''}>
            ${juego.stock > 0 ? 'Agregar al Carrito' : 'Agotado'}
        </button>
        `;

        contenedor.appendChild(card);
    });
}

//Se filtra el catálogo en memoria según la categoría seleccionada en index.html
function filtrarPorCategoria() {
    const seleccion = document.getElementById('filtro-categoria').value;
    if (seleccion === 'todas') {
        renderizarCatalogo(productosCache);
    } else {
        const filtrados = productosCache.filter(j => String(j.categoriaId) === seleccion);
        renderizarCatalogo(filtrados);
    }
}

//S rellena la tabla de juegos actuales en admin.html con botones para editar o eliminar
function renderizarTablaAdmin(lista) {
    const tabla = document.getElementById('tabla-productos');
    if (!tabla) return;

    tabla.innerHTML = '';

    lista.forEach(juego => {
        const precioFormateado = Number(juego.precio).toLocaleString('es-CR', {
            minimumFractionDigits: 2,
            maximumFractionDigits: 2
        });

        const fila = document.createElement('tr');
        fila.innerHTML = `
            <td>${juego.id}</td>
            <td>${juego.nombre}</td>
            <td>${juego.categoriaNombre || 'Sin categoría'}</td>
            <td>₡${precioFormateado}</td>
            <td>${juego.stock}</td>
            <td>
                <button type="button" class="btn-editar" onclick="cargarEnFormulario(${juego.id})">Editar</button>
                <button type="button" class="btn-eliminar" onclick="eliminarProducto(${juego.id}, '${juego.nombre.replace(/'/g, "\\'")}')">Eliminar</button>
            </td>
        `;
        tabla.appendChild(fila);
    });
}

// CREAR (POST) O ACTUALIZAR (PUT)
async function guardarProductoAdmin(event) {
    event.preventDefault();

    const id = document.getElementById('producto-id').value;
    const datos = {
        nombre: document.getElementById('nombre').value.trim(),
        categoriaId: document.getElementById('categoria').value,
        precio: document.getElementById('precio').value,
        stock: document.getElementById('stock').value,
        imagen: document.getElementById('imagen').value.trim(),
        descripcion: document.getElementById('descripcion').value.trim()
    };

    //Si hay un ID en el campo oculto, el envío corresponde a una edición (PUT)
    const esEdicion = id !== '';
    if (esEdicion) {
        datos.id = id;
    }

    try {
        const respuesta = await fetch(API_URL, {
            method: esEdicion ? 'PUT' : 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(datos)
        });

        const resultado = await respuesta.json();

        if (respuesta.ok && resultado.ok) {
            alert(esEdicion
                ? `"${datos.nombre}" actualizado en MySQL.`
                : `"${datos.nombre}" guardado en MySQL.`);
            cancelarEdicion();
            cargarProductos();
        } else {
            alert('No se pudo guardar el videojuego: ' + (resultado.error || 'Error desconocido'));
        }
    } catch (error) {
        console.error('Error al guardar:', error);
        alert('Error de conexión con el servidor.');
    }
}

//Se cargan los datos de un videojuego seleccionado en el formulario de edición de admin.html
function cargarEnFormulario(id) {
    const juego = productosCache.find(j => j.id === id);
    if (!juego) return;

    document.getElementById('producto-id').value = juego.id;
    document.getElementById('nombre').value = juego.nombre;
    document.getElementById('categoria').value = juego.categoriaId;
    document.getElementById('precio').value = juego.precio;
    document.getElementById('stock').value = juego.stock;
    document.getElementById('imagen').value = juego.imagen;
    document.getElementById('descripcion').value = juego.descripcion;

    document.getElementById('titulo-formulario').textContent = `Editando juego #${juego.id}`;
    document.getElementById('btn-guardar').textContent = 'Actualizar Videojuego';
    document.getElementById('btn-cancelar').style.display = 'inline-block';
}

//Se limpia el formulario y devuelve el panel de administración al modo "Agregar juego"
function cancelarEdicion() {
    document.getElementById('form-producto').reset();
    document.getElementById('producto-id').value = '';
    document.getElementById('titulo-formulario').textContent = 'Agregar juego';
    document.getElementById('btn-guardar').textContent = 'Guardar Videojuego';
    document.getElementById('btn-cancelar').style.display = 'none';
}

// ELIMINAR POR ID O NOMBRE (DELETE)
async function eliminarProducto(id, nombre) {
    if (!confirm(`¿Seguro que deseas eliminar "${nombre}" de la base de datos?`)) return;

    try {
        const respuesta = await fetch(`${API_URL}?id=${id}`, {
            method: 'DELETE'
        });

        const resultado = await respuesta.json();

        if (respuesta.ok && resultado.ok) {
            alert(`"${nombre}" eliminado perfectamente.`);
            cargarProductos();
        } else {
            alert('No se elimino el juego.');
        }
    } catch (error) {
        console.error('Error al eliminar:', error);
        alert('Error de conexión con el servidor.');
    }
}

//RENDERIZADO DEL CARRITO Y CONFIRMACIÓN DE PEDIDOS

//Se dibujan los ítems actuales del carrito, calcula subtotales/total y habilita/deshabilita confirmar
function renderizarCarrito() {
    const contenedor = document.getElementById('items-carrito');
    const totalEl = document.getElementById('total-carrito');
    const btnFinalizar = document.getElementById('btn-finalizar-pedido');
    if (!contenedor || !totalEl) return;

    if (carrito.length === 0) {
        contenedor.innerHTML = '<p>El carrito está vacío.</p>';
        totalEl.textContent = 'Total: ₡0.00';
        if (btnFinalizar) btnFinalizar.disabled = true;
        return;
    }

    if (btnFinalizar) btnFinalizar.disabled = false;

    let total = 0;
    contenedor.innerHTML = carrito.map((item, idx) => {
        const cantidad = item.cantidad || 1;
        const subtotal = Number(item.precio) * cantidad;
        total += subtotal;
        const subtotalFmt = subtotal.toLocaleString('es-CR', { minimumFractionDigits: 2, maximumFractionDigits: 2 });

        return `
            <div style="display:flex; justify-content:space-between; align-items:center; gap:0.5rem; margin-bottom:0.5rem;">
                <span>${item.nombre} (x${cantidad}) — ₡${subtotalFmt}</span>
                <button type="button" onclick="quitarDelCarrito(${idx})">Quitar</button>
            </div>
        `;
    }).join('');

    const totalFmt = total.toLocaleString('es-CR', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
    totalEl.textContent = `Total: ₡${totalFmt}`;
}

//Se elimina un elemento del carrito por su índice y actualiza localStorage y la vista
function quitarDelCarrito(index) {
    carrito.splice(index, 1);
    localStorage.setItem('carrito_videojuegos', JSON.stringify(carrito));
    actualizarContador();
    renderizarCarrito();
}

//Valida stock actualizado, verifica sesión activa y envía el pedido por POST a /api/pedidos
async function finalizarPedido() {
    if (carrito.length === 0) {
        alert('Tu carrito está vacío.');
        return;
    }

    //Refresca el catálogo antes de confirmar para validar existencias y stock reales
     await cargarProductos();
const errorValidacion = validarCarritoAntesDeConfirmar();
if (errorValidacion) {
    renderizarCarrito();
    alert(errorValidacion);
    return;
    }

    //Se consulta la sesión activa en el backend para asociar el pedido al usuario autenticado
    let usuarioSesion = null;
    try {
        const respSesion = await fetch('/api/sesion');
        if (respSesion.ok) {
            const dataSesion = await respSesion.json();
            if (dataSesion && dataSesion.activa && dataSesion.usuario) {
                usuarioSesion = dataSesion.usuario;
            }
        }
    } catch (e) {}

    if (!usuarioSesion) {
        alert('Debes iniciar sesión como Usuario para confirmar el pedido.');
        return;
    }

    const total = carrito.reduce((acc, item) => acc + Number(item.precio) * (item.cantidad || 1), 0);
    //Se serializan los ítems en el formato "id:cantidad:precio|..." esperado por SeviHTTP
    const itemsFormateados = carrito
        .map(item => `${item.id}:${item.cantidad || 1}:${Number(item.precio)}`)
        .join('|');

    const payload = {
        idCliente: '1',
        clienteNombre: usuarioSesion,
        usuario: usuarioSesion,
        total: String(total.toFixed(2)),
        items: itemsFormateados
    };

    try {
        const respuesta = await fetch(API_PEDIDOS_URL, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(payload)
        });

        const resultado = await respuesta.json();

        if (respuesta.ok && resultado.ok) {
            alert(`¡Pedido #${resultado.idPedido} confirmado! Stock actualizado en MySQL.`);
            carrito = [];
            localStorage.setItem('carrito_videojuegos', JSON.stringify(carrito));
            actualizarContador();
            renderizarCarrito();
            cargarProductos();
            cargarHistorialPedidos();
        } else {
            alert('No se pudo procesar el pedido: ' + (resultado.error || 'Error desconocido'));
        }
    } catch (error) {
        console.error('Error al enviar pedido:', error);
        alert('Error de conexión con el servidor al confirmar el pedido.');
    }
}

//Se comprueba que cada producto del carrito exista en catálogo y tenga stock suficiente
function validarCarritoAntesDeConfirmar() {
    for (const item of carrito) {
        const productoActual = productosCache.find(p => Number(p.id) === Number(item.id));

        if (!productoActual) {
            return `El producto "${item.nombre}" ya no está disponible en el catálogo.`;
        }

        const cantidadSolicitada = item.cantidad || 1;
        if (productoActual.stock <= 0) {
            return `"${productoActual.nombre}" está agotado.`;
        }

        if (cantidadSolicitada > productoActual.stock) {
            return `Solo quedan ${productoActual.stock} unidad(es) de "${productoActual.nombre}" (tienes ${cantidadSolicitada} en el carrito).`;
        }
    }
    return null;
}

//HISTORIAL DE PEDIDOS

//Se consulta el historial de pedidos desde /api/pedidos (GET) y llama a renderizarHistorialPedidos
async function cargarHistorialPedidos() {
    const contenedor = document.getElementById('historial-pedidos');
    if (!contenedor) return;

    try {
        const respuesta = await fetch(API_PEDIDOS_URL);
        if (!respuesta.ok) throw new Error('Error al cargar el historial de pedidos');

        const pedidos = await respuesta.json();
        renderizarHistorialPedidos(pedidos);
    } catch (error) {
        console.error('Error cargando historial:', error);
        contenedor.innerHTML = '<p>No se pudo cargar el historial de pedidos.</p>';
    }
}

//Se dibuja la lista de pedidos registrados con su ID, cliente, fecha/hora y total en colones
function renderizarHistorialPedidos(pedidos) {
    const contenedor = document.getElementById('historial-pedidos');
    if (!contenedor) return;

    if (!Array.isArray(pedidos) || pedidos.length === 0) {
        contenedor.innerHTML = '<p>Aún no hay pedidos registrados.</p>';
        return;
    }

    contenedor.innerHTML = pedidos.map(p => {
        const totalFmt = Number(p.total).toLocaleString('es-CR', {
            minimumFractionDigits: 2,
            maximumFractionDigits: 2
        });
        const fechaTexto = p.fechaPedido ? String(p.fechaPedido).replace('T', ' ').slice(0, 19) : 'Sin fecha';

        return `
            <div style="padding: 0.75rem; border: 1px solid #3a3f52; border-radius: 6px; margin-bottom: 0.6rem;">
                <div><strong>Pedido #${p.idPedido}</strong> — Cliente: <strong>${p.clienteNombre}</strong></div>
                <div>Fecha y hora: ${fechaTexto}</div>
                <div>Total: ₡${totalFmt}</div>
            </div>
        `;
    }).join('');
}