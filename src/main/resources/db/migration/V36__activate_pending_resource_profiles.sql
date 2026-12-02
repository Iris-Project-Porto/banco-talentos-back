-- Remove a pendência de aprovação somente dos perfis de contas de recurso ativas.
-- Mantém os demais campos, a matrícula e os vínculos de alocação intactos.
UPDATE profiles
SET status = 'ACTIVE'
WHERE status = 'PENDING'
  AND EXISTS (
      SELECT 1
      FROM users
      WHERE users.id = profiles.user_id
        AND users.role = 'RESOURCE'
        AND users.status = 'ACTIVE'
  );
