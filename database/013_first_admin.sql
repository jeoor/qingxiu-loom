-- First registered account becomes the site owner/admin. Existing single-user installs are promoted once.
SET @first_user := (SELECT id FROM app_user WHERE deleted_at IS NULL ORDER BY id ASC LIMIT 1);
SET @has_admin := (SELECT COUNT(*) FROM app_user WHERE role='ADMIN' AND deleted_at IS NULL);
UPDATE app_user SET role='ADMIN' WHERE id=@first_user AND @has_admin=0;
