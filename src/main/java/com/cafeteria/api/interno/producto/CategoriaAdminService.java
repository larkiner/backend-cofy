package com.cafeteria.api.interno.producto;

import com.cafeteria.api.interno.producto.dto.CategoriaRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/** Gestión de categorías del inventario: solo la usa el rol ADMIN (ver SecurityConfig). */
@Service
@RequiredArgsConstructor
public class CategoriaAdminService {

    private final CategoriaRepository categoriaRepository;

    @Transactional(value = "empleadoTransactionManager", readOnly = true)
    public List<Categoria> listarCategorias() {
        return categoriaRepository.findAllByOrderByNombreAsc();
    }

    @Transactional("empleadoTransactionManager")
    public Categoria crearCategoria(CategoriaRequest request) {
        if (categoriaRepository.existsByNombreIgnoreCase(request.nombre().trim())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Ya existe una categoría con ese nombre");
        }
        Categoria categoria = new Categoria();
        categoria.setNombre(request.nombre().trim());
        categoria.setDescripcion(request.descripcion());
        return categoriaRepository.save(categoria);
    }
}
