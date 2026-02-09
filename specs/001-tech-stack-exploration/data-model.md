# Data Model: Tech Stack Exploration

**Date**: 2026-02-09
**Feature**: 001-tech-stack-exploration

This feature's deliverables are documents and a proof-of-concept
skeleton. The data model describes the evaluation entities, not
runtime application entities (those belong in future feature specs).

## Entities

### LanguageCandidate

Represents a programming language under evaluation.

| Field | Type | Description |
|-------|------|-------------|
| name | String | Language name (e.g., "Rust", "Scala") |
| version | String | Target version (e.g., "stable ~1.85", "3.5+ on JVM 21") |
| ecosystem_maturity | Rating (1-5) | Overall ecosystem maturity score |
| community_size | Qualitative | Small / Medium / Large |
| performance_profile | Text | Summary of performance characteristics |

### EvaluationCriterion

Represents a scored dimension in the comparison matrix.

| Field | Type | Description |
|-------|------|-------------|
| name | String | Criterion name (e.g., "Distributed systems support") |
| tier | Enum | Critical / Important / Nice-to-have |
| weight | Integer | Multiplier (3 / 2 / 1) |
| description | Text | What this criterion measures |

### CriterionScore

Represents a candidate's score on one criterion.

| Field | Type | Description |
|-------|------|-------------|
| candidate | LanguageCandidate | Which language |
| criterion | EvaluationCriterion | Which criterion |
| score | Integer (1-5) | Rating |
| rationale | Text | Why this score was given |
| key_libraries | List[String] | Libraries supporting this score |
| gaps | List[String] | Notable gaps or risks |

### TechnologyDecisionRecord

Represents a binding choice for one architectural layer.

| Field | Type | Description |
|-------|------|-------------|
| id | String | TDR identifier (e.g., "TDR-001") |
| layer | String | Architectural layer name |
| chosen | String | Selected technology |
| alternatives_rejected | List[{name, reason}] | What else was considered |
| rationale | Text | Why this was chosen |
| risks | List[String] | Known risks |
| constitution_compliance | Text | How this satisfies constitution principles |

### ProofOfConceptSkeleton

Represents the validation artifact.

| Field | Type | Description |
|-------|------|-------------|
| build_system | String | Build tool (e.g., "sbt") |
| language_version | String | Language + runtime version |
| dependencies | List[{name, version, purpose}] | Key dependencies |
| health_endpoint | String | URL path for health check |
| test_count | Integer | Number of passing tests |

## Relationships

```text
LanguageCandidate --< CriterionScore >-- EvaluationCriterion
     |
     v (winner becomes input to)
TechnologyDecisionRecord (one per architectural layer)
     |
     v (stack validated by)
ProofOfConceptSkeleton
```

## State Transitions

This feature has a linear workflow, not a stateful entity lifecycle:

1. **Research** -> Produces CriterionScores for each candidate
2. **Comparison** -> Weighted scoring produces a recommendation
3. **Decision** -> TDRs document binding choices per layer
4. **Validation** -> Skeleton proves the stack works in practice
