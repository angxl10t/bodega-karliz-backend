-- ==============================================================================
-- Migración v46: Expansión y actualización de precios de galletas
-- Casino (individual 68g S/ 1.20 y Torre 129g S/ 2.80), Tentación (70g S/ 1.20),
-- Glacitas (individual 32g S/ 1.20) y Choco ¡Bum! (33g S/ 1.20).
-- 100% idempotente.
-- ==============================================================================

DO $$
DECLARE
    v_karliz_id BIGINT;
    v_bodega RECORD;
    v_cat_id BIGINT;
    v_prov_alicorp_id BIGINT;
    v_item RECORD;
    v_giro TEXT;
    v_nom_upper TEXT;
    v_stock NUMERIC(12,3);
BEGIN
    -- 1. Actualizar precios de Casino y Tentación individuales existentes en Preset Global
    UPDATE catalogo_starter_pack_global
    SET precio_venta = 1.20,
        precio_costo = 0.90,
        activo = TRUE
    WHERE codigo_barras IN (
        '7750115010059', -- Galleta Casino Fresa 68g
        '7750115010301', -- Galleta Casino Menta 68g
        '7750115010158', -- Galleta Casino Menta 68g (legacy v16)
        '7750115010318', -- Galleta Casino Chocolate 68g
        '7750115010257', -- Galleta Casino Chocolate Choco 68g (legacy v16)
        '7750115010356', -- Galleta Casino Lúcuma 68g
        '7750115010073', -- Galleta Tentación Chocolate 70g
        '7750115010325', -- Galleta Tentación Vainilla 70g
        '7750115010363'  -- Galleta Tentación Naranja 70g
    );

    -- 2. Registrar nuevas presentaciones de Casino, Tentación, Glacitas y Choco ¡Bum! en Preset Global
    INSERT INTO catalogo_starter_pack_global (
        codigo_barras, nombre, marca, categoria, precio_venta, precio_costo, imagen_url, activo
    ) VALUES
        ('7750115010373', 'Galleta Casino Vainilla 68g', 'Victoria', 'Golosinas y Chocolates', 1.20, 0.90, 'packshots/galleta_casino.png', TRUE),
        ('7750115010380', 'Galleta Casino Alfajor 68g', 'Victoria', 'Golosinas y Chocolates', 1.20, 0.90, 'packshots/galleta_casino.png', TRUE),
        ('7750115010397', 'Galleta Casino Coco 68g', 'Victoria', 'Golosinas y Chocolates', 1.20, 0.90, 'packshots/galleta_casino.png', TRUE),
        ('7750243010115', 'Galletas Casino Fresa Torre 129g', 'Victoria', 'Golosinas y Chocolates', 2.80, 2.15, 'packshots/galleta_casino.png', TRUE),
        ('7750243010122', 'Galletas Casino Menta Torre 129g', 'Victoria', 'Golosinas y Chocolates', 2.80, 2.15, 'packshots/galleta_casino.png', TRUE),
        ('7750243010139', 'Galletas Casino Chocolate Torre 129g', 'Victoria', 'Golosinas y Chocolates', 2.80, 2.15, 'packshots/galleta_casino.png', TRUE),
        ('7750243010146', 'Galletas Casino Vainilla Torre 129g', 'Victoria', 'Golosinas y Chocolates', 2.80, 2.15, 'packshots/galleta_casino.png', TRUE),
        ('7750243010153', 'Galletas Casino Lúcuma Torre 129g', 'Victoria', 'Golosinas y Chocolates', 2.80, 2.15, 'packshots/galleta_casino.png', TRUE),
        ('7750243010160', 'Galletas Casino Alfajor Torre 129g', 'Victoria', 'Golosinas y Chocolates', 2.80, 2.15, 'packshots/galleta_casino.png', TRUE),
        ('7750243010177', 'Galletas Casino Coco Torre 129g', 'Victoria', 'Golosinas y Chocolates', 2.80, 2.15, 'packshots/galleta_casino.png', TRUE),
        ('7750243077637', 'Galleta Tentación Coco 70g', 'Victoria', 'Golosinas y Chocolates', 1.20, 0.90, 'packshots/galleta_tentacion.png', TRUE),
        ('7750243031455', 'Galleta Glacitas Toffee 32g', 'Victoria', 'Golosinas y Chocolates', 1.20, 0.90, 'packshots/galleta_glacitas.png', TRUE),
        ('7750243031486', 'Galleta Glacitas Choconieve 32g', 'Victoria', 'Golosinas y Chocolates', 1.20, 0.90, 'packshots/galleta_glacitas.png', TRUE),
        ('7750243031448', 'Galleta Glacitas Fresa 32g', 'Victoria', 'Golosinas y Chocolates', 1.20, 0.90, 'packshots/galleta_glacitas.png', TRUE),
        ('7750243031479', 'Galleta Glacitas Chocolate 32g', 'Victoria', 'Golosinas y Chocolates', 1.20, 0.90, 'packshots/galleta_glacitas.png', TRUE),
        ('7750243082693', 'Galleta Choco ¡Bum! 33g', 'Victoria', 'Golosinas y Chocolates', 1.20, 0.90, 'packshots/galleta_choco_bum.png', TRUE)
    ON CONFLICT (codigo_barras) DO UPDATE SET
        nombre = EXCLUDED.nombre,
        marca = EXCLUDED.marca,
        categoria = EXCLUDED.categoria,
        precio_venta = EXCLUDED.precio_venta,
        precio_costo = EXCLUDED.precio_costo,
        imagen_url = EXCLUDED.imagen_url,
        activo = TRUE;

    -- 3. Identificar Bodega KARLIZ para ajuste de precios y stock visible
    SELECT id_bodega INTO v_karliz_id
    FROM bodegas
    WHERE id_bodega = 1 OR nombre_comercial ILIKE '%KARLIZ%'
    ORDER BY id_bodega ASC
    LIMIT 1;

    -- Actualizar precios en Bodega KARLIZ (y en tiendas que mantengan tarifas base S/ 1.00 o S/ 1.50)
    UPDATE productos
    SET precio_venta = 1.20,
        precio_costo = 0.90
    WHERE (
        codigo_barras IN (
            '7750115010059', '7750115010301', '7750115010158',
            '7750115010318', '7750115010257', '7750115010356',
            '7750115010073', '7750115010325', '7750115010363'
        )
        OR LOWER(TRIM(nombre)) IN (
            'galleta casino fresa 68g',
            'galleta casino menta 68g',
            'galleta casino chocolate 68g',
            'galleta casino chocolate choco 68g',
            'galleta casino lúcuma 68g',
            'galleta tentación chocolate 70g',
            'galleta tentación vainilla 70g',
            'galleta tentación naranja 70g'
        )
    )
    AND (
        (v_karliz_id IS NOT NULL AND id_bodega = v_karliz_id)
        OR precio_venta IN (1.00, 1.50)
    );

    -- 4. Sembrar presentaciones faltantes en todas las bodegas activas de giro BODEGA / GENERAL
    FOR v_bodega IN
        SELECT id_bodega, nombre_comercial, giro_negocio
        FROM bodegas
        WHERE estado = TRUE
    LOOP
        v_giro := UPPER(TRIM(COALESCE(v_bodega.giro_negocio, '')));
        v_nom_upper := UPPER(TRIM(COALESCE(v_bodega.nombre_comercial, '')));
        IF v_giro = '' THEN
            IF v_nom_upper LIKE '%POLLER%' OR v_nom_upper LIKE '%BRASA%' THEN
                v_giro := 'POLLERIA';
            ELSIF v_nom_upper LIKE '%CHIFA%' OR v_nom_upper LIKE '%ORIENTAL%' THEN
                v_giro := 'CHIFA';
            ELSIF v_nom_upper LIKE '%FAST%' OR v_nom_upper LIKE '%BURGER%' OR v_nom_upper LIKE '%SANGUCH%' THEN
                v_giro := 'FASTFOOD';
            END IF;
        END IF;

        IF v_giro <> '' AND v_giro NOT IN ('BODEGA', 'GENERAL') THEN
            CONTINUE;
        END IF;

        IF (v_karliz_id IS NOT NULL AND v_bodega.id_bodega = v_karliz_id) OR v_nom_upper LIKE '%KARLIZ%' THEN
            v_stock := 18.000;
        ELSE
            v_stock := 0.000;
        END IF;

        SELECT id_categoria INTO v_cat_id
        FROM categorias
        WHERE id_bodega = v_bodega.id_bodega
          AND LOWER(TRIM(nombre)) = 'golosinas y chocolates'
        LIMIT 1;

        IF v_cat_id IS NULL THEN
            SELECT id_categoria INTO v_cat_id
            FROM categorias
            WHERE id_bodega = v_bodega.id_bodega
              AND estado = TRUE
            ORDER BY id_categoria ASC
            LIMIT 1;
        END IF;

        IF v_cat_id IS NULL THEN
            CONTINUE;
        END IF;

        SELECT id_proveedor INTO v_prov_alicorp_id
        FROM proveedores
        WHERE id_bodega = v_bodega.id_bodega
          AND ruc = '20100055237'
          AND estado = TRUE
        LIMIT 1;

        FOR v_item IN
            SELECT * FROM (VALUES
                ('7750115010373', 'Galleta Casino Vainilla 68g', 'Victoria', 1.20, 0.90, 'packshots/galleta_casino.png'),
                ('7750115010380', 'Galleta Casino Alfajor 68g', 'Victoria', 1.20, 0.90, 'packshots/galleta_casino.png'),
                ('7750115010397', 'Galleta Casino Coco 68g', 'Victoria', 1.20, 0.90, 'packshots/galleta_casino.png'),
                ('7750243010115', 'Galletas Casino Fresa Torre 129g', 'Victoria', 2.80, 2.15, 'packshots/galleta_casino.png'),
                ('7750243010122', 'Galletas Casino Menta Torre 129g', 'Victoria', 2.80, 2.15, 'packshots/galleta_casino.png'),
                ('7750243010139', 'Galletas Casino Chocolate Torre 129g', 'Victoria', 2.80, 2.15, 'packshots/galleta_casino.png'),
                ('7750243010146', 'Galletas Casino Vainilla Torre 129g', 'Victoria', 2.80, 2.15, 'packshots/galleta_casino.png'),
                ('7750243010153', 'Galletas Casino Lúcuma Torre 129g', 'Victoria', 2.80, 2.15, 'packshots/galleta_casino.png'),
                ('7750243010160', 'Galletas Casino Alfajor Torre 129g', 'Victoria', 2.80, 2.15, 'packshots/galleta_casino.png'),
                ('7750243010177', 'Galletas Casino Coco Torre 129g', 'Victoria', 2.80, 2.15, 'packshots/galleta_casino.png'),
                ('7750243077637', 'Galleta Tentación Coco 70g', 'Victoria', 1.20, 0.90, 'packshots/galleta_tentacion.png'),
                ('7750243031455', 'Galleta Glacitas Toffee 32g', 'Victoria', 1.20, 0.90, 'packshots/galleta_glacitas.png'),
                ('7750243031486', 'Galleta Glacitas Choconieve 32g', 'Victoria', 1.20, 0.90, 'packshots/galleta_glacitas.png'),
                ('7750243031448', 'Galleta Glacitas Fresa 32g', 'Victoria', 1.20, 0.90, 'packshots/galleta_glacitas.png'),
                ('7750243031479', 'Galleta Glacitas Chocolate 32g', 'Victoria', 1.20, 0.90, 'packshots/galleta_glacitas.png'),
                ('7750243082693', 'Galleta Choco ¡Bum! 33g', 'Victoria', 1.20, 0.90, 'packshots/galleta_choco_bum.png')
            ) AS t(ean, nombre, marca, pventa, pcosto, img)
        LOOP
            IF NOT EXISTS (
                SELECT 1
                FROM productos
                WHERE id_bodega = v_bodega.id_bodega
                  AND (
                      codigo_barras = v_item.ean
                      OR codigo = 'PROD-' || v_item.ean
                      OR LOWER(TRIM(nombre)) = LOWER(TRIM(v_item.nombre))
                  )
            ) THEN
                INSERT INTO productos (
                    codigo, codigo_barras, nombre, marca, precio_venta, precio_costo,
                    stock_actual, stock_minimo, controla_vencimiento, imagen_url,
                    id_categoria, id_bodega, id_proveedor, estado
                ) VALUES (
                    'PROD-' || v_item.ean,
                    v_item.ean,
                    v_item.nombre,
                    v_item.marca,
                    v_item.pventa,
                    v_item.pcosto,
                    v_stock,
                    5.000,
                    FALSE,
                    v_item.img,
                    v_cat_id,
                    v_bodega.id_bodega,
                    v_prov_alicorp_id,
                    TRUE
                );
            END IF;
        END LOOP;
    END LOOP;
END $$;
