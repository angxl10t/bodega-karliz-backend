-- ==============================================================================
-- Migración v47: Asignación de packshots individuales por sabor y presentación
-- para galletas Casino (68g y Torre 129g), Tentación (70g) y Glacitas (32g).
-- 100% idempotente.
-- ==============================================================================

DO $$
DECLARE
    v_map RECORD;
BEGIN
    FOR v_map IN
        SELECT * FROM (VALUES
            -- Casino Individual 68g
            ('7750115010059', 'galleta casino fresa 68g',           'packshots/galleta_casino_fresa.png'),
            ('7750115010301', 'galleta casino menta 68g',           'packshots/galleta_casino_menta.png'),
            ('7750115010158', 'galleta casino menta 68g',           'packshots/galleta_casino_menta.png'),
            ('7750115010318', 'galleta casino chocolate 68g',       'packshots/galleta_casino_chocolate.png'),
            ('7750115010257', 'galleta casino chocolate choco 68g', 'packshots/galleta_casino_chocolate.png'),
            ('7750115010356', 'galleta casino lúcuma 68g',          'packshots/galleta_casino_lucuma.png'),
            ('7750115010373', 'galleta casino vainilla 68g',        'packshots/galleta_casino_vainilla.png'),
            ('7750115010380', 'galleta casino alfajor 68g',         'packshots/galleta_casino_alfajor.png'),
            ('7750115010397', 'galleta casino coco 68g',            'packshots/galleta_casino_coco.png'),

            -- Casino Torre 129g
            ('7750243010115', 'galletas casino fresa torre 129g',     'packshots/galleta_casino.png'),
            ('7750243010122', 'galletas casino menta torre 129g',     'packshots/galleta_casino_torre_menta.png'),
            ('7750243010139', 'galletas casino chocolate torre 129g', 'packshots/galleta_casino_torre_chocolate.png'),
            ('7750243010146', 'galletas casino vainilla torre 129g',  'packshots/galleta_casino_torre_vainilla.png'),
            ('7750243010153', 'galletas casino lúcuma torre 129g',    'packshots/galleta_casino_torre_lucuma.png'),
            ('7750243010160', 'galletas casino alfajor torre 129g',   'packshots/galleta_casino_torre_alfajor.png'),
            ('7750243010177', 'galletas casino coco torre 129g',      'packshots/galleta_casino_torre_coco.png'),

            -- Tentación Individual 70g
            ('7750115010073', 'galleta tentación chocolate 70g', 'packshots/galleta_tentacion_chocolate.png'),
            ('7750115010325', 'galleta tentación vainilla 70g',  'packshots/galleta_tentacion_vainilla.png'),
            ('7750115010363', 'galleta tentación naranja 70g',   'packshots/galleta_tentacion_naranja.png'),
            ('7750243077637', 'galleta tentación coco 70g',      'packshots/galleta_tentacion_coco.png'),

            -- Glacitas Individual 32g (empaque vertical peruano por sabor)
            ('7750243031455', 'galleta glacitas toffee 32g',     'packshots/galleta_glacitas_toffee.png'),
            ('7750243031486', 'galleta glacitas choconieve 32g', 'packshots/galleta_glacitas_choconieve.png'),
            ('7750243031448', 'galleta glacitas fresa 32g',      'packshots/galleta_glacitas_fresa.png'),
            ('7750243031479', 'galleta glacitas chocolate 32g',  'packshots/galleta_glacitas_chocolate.png'),

            -- Choco ¡Bum! 33g
            ('7750243082693', 'galleta choco ¡bum! 33g',         'packshots/galleta_choco_bum.png')
        ) AS t(ean, nombre_norm, img)
    LOOP
        UPDATE catalogo_starter_pack_global
        SET imagen_url = v_map.img
        WHERE codigo_barras = v_map.ean
           OR LOWER(TRIM(nombre)) = v_map.nombre_norm;

        UPDATE productos
        SET imagen_url = v_map.img
        WHERE codigo_barras = v_map.ean
           OR LOWER(TRIM(nombre)) = v_map.nombre_norm;
    END LOOP;
END $$;
