.PHONY: check check-backend check-frontend check-policy check-commits check-test-docker

BASE_REF ?= origin/main
HEAD_REF ?= HEAD

check: check-policy check-backend check-frontend

check-backend:
	@if [ -f freesia-admin/pom.xml ]; then \
		cd freesia-admin && mvn -B test; \
	elif git cat-file -e HEAD:freesia-admin/pom.xml 2>/dev/null; then \
		echo 'error: committed backend entrypoint is missing' >&2; exit 1; \
	else \
		echo 'Policy-only bootstrap: backend package is not committed yet.'; \
	fi

check-frontend:
	@if [ -f freesia-web/package.json ]; then \
		pnpm --dir freesia-web lint && pnpm --dir freesia-web test && pnpm --dir freesia-web build; \
	elif git cat-file -e HEAD:freesia-web/package.json 2>/dev/null; then \
		echo 'error: committed frontend entrypoint is missing' >&2; exit 1; \
	else \
		echo 'Policy-only bootstrap: frontend package is not committed yet.'; \
	fi

check-policy:
	python3 scripts/repository_policy.py self-check
	python3 -m unittest discover -s tests/repository_policy -p 'test_*.py'

check-commits:
	python3 scripts/repository_policy.py commits "$(BASE_REF)" "$(HEAD_REF)"

check-test-docker:
	python3 scripts/check_test_docker.py

.PHONY: benchmark-smoke benchmark-prepare benchmark-clean

export BENCH_LANGUAGE ?= en

benchmark-smoke:
	python3 benchmarks/benchmark.py smoke --language "$$BENCH_LANGUAGE"

benchmark-prepare:
	python3 benchmarks/benchmark.py prepare --language "$$BENCH_LANGUAGE" --scale "$$SCALE" $${CONFIRM_LARGE:+--confirm-large="$$CONFIRM_LARGE"} \
		$${INDEX_BUILD:+--index-build="$$INDEX_BUILD"}

benchmark-clean:
	python3 benchmarks/benchmark.py clean "$$RUN"

.PHONY: benchmark-sql

benchmark-sql:
	python3 benchmarks/sql_runner.py "$$RUN" $${CASE:+--case="$$CASE"} $${CLIENTS:+--clients="$$CLIENTS"} \
		$${TRANSACTIONS:+--transactions="$$TRANSACTIONS"} $${BENCH_CACHE:+--cache="$$BENCH_CACHE"}

.PHONY: benchmark-http

benchmark-http:
	python3 benchmarks/http_runner.py --language "$$BENCH_LANGUAGE" $${SCALE:+--scale="$$SCALE"} \
		$${CASE:+--case="$$CASE"} $${CLIENTS:+--clients="$$CLIENTS"} $${TRANSACTIONS:+--transactions="$$TRANSACTIONS"} \
		$${INDEX_BUILD:+--index-build="$$INDEX_BUILD"} $${CONFIRM_LARGE:+--confirm-large="$$CONFIRM_LARGE"}

.PHONY: benchmark-hot

benchmark-hot:
	python3 benchmarks/http_runner.py --suite hot --language "$$BENCH_LANGUAGE" \
		$${CASE:+--case="$$CASE"} $${CLIENTS:+--clients="$$CLIENTS"} $${TRANSACTIONS:+--transactions="$$TRANSACTIONS"}
