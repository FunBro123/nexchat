-- Optimize auth.uid() evaluation in public RLS policies.
-- Wrapping the stable auth lookup in a scalar subquery lets PostgreSQL
-- evaluate it once per statement rather than once per candidate row.
DO $migration$
DECLARE
  p record;
  using_expr text;
  check_expr text;
  roles_sql text;
  statement_sql text;
BEGIN
  FOR p IN
    SELECT *
    FROM pg_policies
    WHERE schemaname = 'public'
      AND (
        coalesce(qual, '') LIKE '%auth.uid()%'
        OR coalesce(with_check, '') LIKE '%auth.uid()%'
      )
  LOOP
    using_expr := CASE
      WHEN p.qual IS NULL THEN NULL
      ELSE replace(p.qual, 'auth.uid()', '(select auth.uid())')
    END;
    check_expr := CASE
      WHEN p.with_check IS NULL THEN NULL
      ELSE replace(p.with_check, 'auth.uid()', '(select auth.uid())')
    END;
    roles_sql := array_to_string(
      ARRAY(SELECT quote_ident(role_name) FROM unnest(p.roles) AS role_name),
      ', '
    );

    EXECUTE format('DROP POLICY %I ON %I.%I', p.policyname, p.schemaname, p.tablename);

    statement_sql := format(
      'CREATE POLICY %I ON %I.%I AS %s FOR %s TO %s',
      p.policyname, p.schemaname, p.tablename,
      lower(p.permissive), p.cmd, roles_sql
    );
    IF using_expr IS NOT NULL THEN
      statement_sql := statement_sql || format(' USING (%s)', using_expr);
    END IF;
    IF check_expr IS NOT NULL THEN
      statement_sql := statement_sql || format(' WITH CHECK (%s)', check_expr);
    END IF;
    EXECUTE statement_sql;
  END LOOP;
END
$migration$;
