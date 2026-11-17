package com.cafeteria.api.interno.producto;

import com.cafeteria.api.config.CacheConfig;
import com.cafeteria.api.interno.producto.dto.ProductoRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/** Gestión de productos del inventario: solo la usa el rol ADMIN (ver SecurityConfig). Las categorías: {@link CategoriaAdminService}. */
@Service
@RequiredArgsConstructor
public class ProductoAdminService {

    private final ProductoRepository productoRepository;
    private final CategoriaRepository categoriaRepository;

    // ----------------------- PRODUCTOS -----------------------

    @Transactional(value = "empleadoTransactionManager", readOnly = true)
    public List<Producto> listarProductos() {
        return productoRepository.findAllByOrderByCategoriaIdAscNombreAsc();
    }

    // Las altas/cambios de producto invalidan el caché público del menú
    // (VW_MENU), que el lado cliente sirve cacheado.
    @CacheEvict(value = CacheConfig.CACHE_MENU, allEntries = true)
    @Transactional("empleadoTransactionManager")
    public Producto crearProducto(ProductoRequest request) {
        validarCategoria(request.categoriaId());

        Producto producto = new Producto();
        aplicar(producto, request);
        return productoRepository.save(producto);
    }

    @CacheEvict(value = CacheConfig.CACHE_MENU, allEntries = true)
    @Transactional("empleadoTransactionManager")
    public Producto actualizarProducto(Long id, ProductoRequest request) {
        Producto producto = productoRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Producto no encontrado"));
        validarCategoria(request.categoriaId());

        aplicar(producto, request);
        return productoRepository.save(producto);
    }

    // ----------------------------------------------------------

    private void validarCategoria(Long categoriaId) {
        if (!categoriaRepository.existsById(categoriaId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "La categoría " + categoriaId + " no existe");
        }
    }

    private static void aplicar(Producto producto, ProductoRequest request) {
        producto.setNombre(request.nombre().trim());
        producto.setDescripcion(request.descripcion());
        producto.setPrecio(request.precio());
        producto.setCategoriaId(request.categoriaId());
        producto.setDisponible(request.disponible() != null ? request.disponible() : "S");
        producto.setImagenUrl(request.imagenUrl());
    }
}
