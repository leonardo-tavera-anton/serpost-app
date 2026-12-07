# SERPOST App

Aplicación de escritorio implementada con Java 25 y Java Swing. El cliente utiliza el backend existente de Serpost, que conserva el acceso a la misma base de datos del proyecto.

## Ejecutar

Requisitos: JDK 25 y Maven. Desde la carpeta del proyecto:

```powershell
$env:Path = [System.Environment]::GetEnvironmentVariable("Path","Machine") + ";" + [System.Environment]::GetEnvironmentVariable("Path","User")
mvn clean package
java -jar target/serpost-app-1.0.0.jar
```

El servicio backend predeterminado es `http://localhost:8081`. La aplicación guarda la URL configurada en **Conexión al servicio** para los siguientes inicios. Si cliente y backend están en equipos distintos, reemplaza `localhost` por la IP del equipo que ejecuta el backend.

El cliente está preparado para el perfil de desarrollo `local` y no envía tokens. Para levantar el backend vecino incluido en `Serpost_Backend`, abre otra terminal en esa carpeta y ejecuta:

```powershell
Copy-Item .env.example .env   # solo la primera vez
docker compose up --build
```

Espera a que Docker indique que el backend está listo y vuelve a pulsar **Actualizar lista**. Compose configura el perfil `local` y publica el servicio en `http://localhost:8081`. Si el cliente muestra `HTTP 401`, ese puerto está atendido por otro backend o por uno iniciado sin el perfil `local`; detén esa instancia y vuelve a iniciar el backend con el comando anterior. No uses el perfil `local` en producción. La integración de autenticación para producción queda fuera del alcance actual.

## Arquitectura

```text
Cliente Java Swing → HTTP → Backend Serpost → Base de datos existente
```

El cliente no crea otra base de datos ni se conecta directamente a ella. La comunicación HTTP usa el formato que ya acepta el backend.

## Funciones

- El flujo principal se presenta en orden: **01 Cliente → 02 Envío → 03 Tarifa → 04 Boleta → 05 Cobro → 06 Guía → 07 Logística**. El cobro toma el importe y la moneda de la tarifa aplicada; en Logística, la ruta se habilita tras completar la clasificación y la distribución tras consultar la ruta.
- Los IDs de clientes, envíos, cobros, guías y operaciones logísticas son UUID aleatorios generados por el backend. La interfaz muestra los IDs devueltos por los servicios y reutiliza los IDs de los registros anteriores, sin inventarlos en el cliente.
- Registrar, consultar por ID, actualizar y eliminar clientes. La aplicación valida los tipos y formatos de documento, nombres, dirección, correo y límites de longitud antes de enviar.
- El registro de clientes acepta DNI, RUC, CE y pasaporte; teléfono y correo son opcionales.
- Registrar y consultar envíos por ID, y aplicar su tarifa mediante `PUT /envios/{id_envio}/tarifa`.
- El registro de envíos requiere UUID válidos y distintos para remitente y destinatario, peso entre 0.001 y 30 kg, contenido de hasta 500 caracteres y una línea de negocio permitida (Personal, Empresarial, Encomienda o Filatelia).
- Validar y normalizar las direcciones de origen y destino en Envíos: son obligatorias, deben tener entre 8 y 150 caracteres e incluir letras y números. Los errores aparecen en rojo bajo cada campo y bloquean el POST y la simulación hasta corregirlos. Hay autocompletado local con direcciones de clientes ya registrados; no consulta servicios externos ni comprueba la correspondencia geográfica real.
- Calcular tarifas con `POST /tarifas/calculos`, mostrando tarifa base, recargos, IGV, total y moneda devueltos por el servicio.
- Guardar localmente en la boleta el desglose del servicio y continuar desde ella a la guía.
- Registrar y consultar el pago desde la pestaña Cobro mediante `POST /cobros` y `GET /cobros/{id_cobro}`; Boleta muestra el estado y la guía solo se habilita cuando el servicio devuelve `estado_pago: aprobado`.
- La pestaña Cobro ofrece una interfaz dedicada para `RegistrarCobro`: exige `id_envio` UUID, monto mayor que cero, código de moneda de tres letras y un medio permitido (efectivo, tarjeta o transferencia); requiere referencia de hasta 100 caracteres para pagos digitales y muestra `id_cobro`, `estado_pago` y `fecha_hora`.
- Los errores locales y las respuestas de error del backend se presentan mediante `JOptionPane.showMessageDialog`, con el mensaje y el estado HTTP cuando están disponibles.
- Seguir el flujo de guía en orden: generar con `POST /guias`, consultar con `GET /guias/{codigo_guia}` y luego abrir el enlace de seguimiento.

## Logística de envíos

La pestaña **Logística** integra los cuatro servicios del Proceso 2:

- **Clasificación CCPL**: envía guía, centro, peso, ubigeo y tipo de envío a `POST /clasificaciones`; permite consultar el procesamiento asíncrono con `GET /solicitudes/{id_solicitud}`.
- **Ruta**: asigna lote, zona y fecha con `POST /rutas`; permite consultar la solicitud y luego recuperar la ruta y sus paradas con `GET /rutas/{id_ruta}`.
- **Distribución**: registra el intento de última milla con `POST /entregas` y consulta sus datos con `GET /entregas/{id_intento}`. Exige evidencia de imagen de firma/foto si el resultado es `entregado`; se puede seleccionar un archivo o indicar una URL/ruta con extensión de imagen compatible.
- **Trazabilidad**: registra transiciones válidas con `POST /envios/{codigo_guia}/estados` y muestra el historial con `GET /envios/{codigo_guia}/estados`.

El cliente valida campos obligatorios, UUID, formatos de fecha, límites numéricos y longitudes antes de enviar. Para una entrega confirmada exige una referencia de evidencia de imagen de hasta 2048 caracteres (PNG, JPG, GIF, WEBP, BMP o TIFF); la geolocalización es opcional, pero si se envía requiere ambas coordenadas dentro de rango y con hasta seis decimales. Los errores locales y del backend se muestran mediante `JOptionPane.showMessageDialog`. Los servicios requieren el perfil local sin token o una configuración OAuth válida fuera de ese perfil.

## Colección de Postman

Importa [`postman/serpost-api.postman_collection.json`](postman/serpost-api.postman_collection.json) en Postman para encontrar las solicitudes organizadas según los pasos **01 Clientes → 07 Logística**. La colección usa `http://localhost:8081` como `baseUrl`, captura los IDs devueltos para encadenar solicitudes y marca el DELETE de cliente como limpieza manual. Las solicitudes de clasificación y ruta son asíncronas: repite el GET de su solicitud hasta que el estado sea `completada`. La boleta se genera localmente en la aplicación y no tiene endpoint independiente.

## Alcance respecto al documento SOA

El trabajo se limita a los procesos 1 y 2 del documento SOA. El cliente de escritorio implementa el flujo del Proceso 1 (Cliente, Envío, Tarifas, Cobro y Guía/Rastreo) y ahora también las interfaces de los cuatro servicios del Proceso 2: Clasificación CCPL, Ruta, Distribución de última milla y Trazabilidad. Los procesos 3 (Reclamos) y 4 (Filatelia) no forman parte del alcance.

El servicio `Cobro` registra pagos de envíos; no implementa el cobro de productos filatélicos.
