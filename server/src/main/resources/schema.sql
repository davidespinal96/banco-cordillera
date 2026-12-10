CREATE SEQUENCE IF NOT EXISTS CDT_SEQ START WITH 148;
CREATE SEQUENCE IF NOT EXISTS CERT_SEQ START WITH 4812;
CREATE TABLE IF NOT EXISTS cuenta (
  numero VARCHAR(20) PRIMARY KEY, cliente_id VARCHAR(20) NOT NULL, tipo VARCHAR(20) NOT NULL,
  estado VARCHAR(20) NOT NULL, saldo BIGINT NOT NULL CHECK (saldo >= 0)
);
CREATE TABLE IF NOT EXISTS tasa_publicacion (
  version VARCHAR(64) PRIMARY KEY, publicada_en TIMESTAMP WITH TIME ZONE NOT NULL UNIQUE
);
CREATE TABLE IF NOT EXISTS tasa_cdt (
  id BIGINT PRIMARY KEY, version VARCHAR(64) NOT NULL REFERENCES tasa_publicacion(version),
  plazo_desde INT NOT NULL, plazo_hasta INT NOT NULL, monto_desde BIGINT NOT NULL,
  monto_hasta BIGINT NOT NULL, tasa_ea DECIMAL(5,2) NOT NULL,
  CHECK (plazo_desde <= plazo_hasta), CHECK (monto_desde <= monto_hasta)
);
CREATE INDEX IF NOT EXISTS ix_tasa_rango ON tasa_cdt(version, plazo_desde, plazo_hasta, monto_desde, monto_hasta);
CREATE TABLE IF NOT EXISTS calendario_publicacion (
  version VARCHAR(64) PRIMARY KEY, publicada_en TIMESTAMP WITH TIME ZONE NOT NULL UNIQUE,
  vigente_desde DATE NOT NULL, vigente_hasta DATE NOT NULL, CHECK (vigente_desde <= vigente_hasta)
);
CREATE TABLE IF NOT EXISTS festivo (
  version VARCHAR(64) NOT NULL REFERENCES calendario_publicacion(version),
  fecha DATE NOT NULL, descripcion VARCHAR(100) NOT NULL,
  PRIMARY KEY(version, fecha)
);
CREATE TABLE IF NOT EXISTS cdt (
  id VARCHAR(20) PRIMARY KEY, cliente_id VARCHAR(20) NOT NULL, cuenta_origen VARCHAR(20) NOT NULL,
  monto BIGINT NOT NULL, plazo_dias INT NOT NULL, tasa_ea VARCHAR(8) NOT NULL,
  fecha_apertura DATE NOT NULL, fecha_vencimiento DATE NOT NULL, dias_efectivos INT NOT NULL,
  rendimiento_bruto BIGINT NOT NULL, retencion BIGINT NOT NULL, valor_neto BIGINT NOT NULL,
  pago VARCHAR(30) NOT NULL, tasa_publicacion_version VARCHAR(64) REFERENCES tasa_publicacion(version),
  calendario_version VARCHAR(64) REFERENCES calendario_publicacion(version),
  creado_en TIMESTAMP WITH TIME ZONE NOT NULL, estado VARCHAR(20) NOT NULL,
  numero_certificado VARCHAR(30), constituido_en TIMESTAMP WITH TIME ZONE
);
ALTER TABLE cdt ADD COLUMN IF NOT EXISTS tasa_publicacion_version VARCHAR(64);
ALTER TABLE cdt ADD COLUMN IF NOT EXISTS calendario_version VARCHAR(64);
