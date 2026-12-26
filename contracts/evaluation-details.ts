/** Typed projections of the versioned evaluation.details payloads.
 * Transport DTOs remain generated in api-types.d.ts. Never coerce a null score to zero.
 */
export type NumericScalarDetails = {
  accepted: boolean;
  reason: string;
  scope: string;
};
export type StructuredMathDetails = {
  questions: Array<{
    id: string;
    status: "COMPLETED" | "INVALID_OUTPUT";
    accepted: boolean;
    weight: number;
  }>;
  scope: string;
};
export type ExecutionCaseStatus =
  | "PASSED" | "WRONG_ANSWER" | "TIME_LIMIT" | "MEMORY_LIMIT"
  | "RUNTIME_ERROR" | "OUTPUT_LIMIT" | "STARTUP_ERROR";
export type ExecutionDetails = {
  cases: Array<{ status: ExecutionCaseStatus; wallMilliseconds: number }>;
  passed: number;
  total: number;
  environment: { image: string; isolation: "runsc"; profile: "PYTHON_312_V1" | "NODE_22_V1" };
  scope: string;
};
export type HumanRubricDetails = {
  status: "COMPLETED" | "UNVERIFIABLE";
  ratings: Record<string, { score: number; evidence: string }>;
  note: string;
};
export type EvaluationDetailsByMethod = {
  IMAGE_ANSWERS_V1: ImageAnswerDetails;
  NUMERIC_SCALAR_V1: NumericScalarDetails;
  MATH_STRUCTURED_V1: StructuredMathDetails;
  HUMAN_RUBRIC_V1: HumanRubricDetails;
  HIDDEN_TESTS_V1: ExecutionDetails;
  HTTP_TESTS_V1: ExecutionDetails;
};
export type ImageAnswerDetails = {
  answered: number;
  total: number;
  coverage: number;
  cases: Array<{id:string;status:"CORRECT"|"INCORRECT"|"MISSING";score?:number}>;
  interpretation: string;
};
