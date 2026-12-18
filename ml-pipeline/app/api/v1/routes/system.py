"""
===============================================================================
DevInsight AI - System Routes
===============================================================================
"""

from fastapi import APIRouter, Depends, Request, Response, status

from app.api.v1.dependencies import get_prediction_service, verify_internal_api_key
from app.bootstrap.system import SystemBootstrap
from app.services.system_service import SystemService

from app.api.v1.schemas.responses.health_response import HealthResponse
from app.api.v1.schemas.responses.model_info_response import (
    ModelInfoResponse,
)

router = APIRouter(
    prefix="/api/v1/system",
    tags=["System"],
)


@router.get("/shadow", dependencies=[Depends(verify_internal_api_key)])
def shadow_metrics(service=Depends(get_prediction_service)):
    """Comparison counts in log rows since this worker started."""
    return service.shadow_stats()


def get_system_service() -> SystemService:
    """
    Dependency provider for SystemService.
    """
    return SystemBootstrap.create()


@router.get(
    "/health",
    response_model=HealthResponse,
)
def health(
    system_service: SystemService = Depends(get_system_service),
) -> HealthResponse:
    """
    Returns the operational health of the ML service.
    """
    return system_service.get_health()


@router.get(
    "/ready",
    status_code=status.HTTP_204_NO_CONTENT,
    responses={status.HTTP_503_SERVICE_UNAVAILABLE: {"description": "Model unavailable"}},
)
def ready(
    request: Request,
    system_service: SystemService = Depends(get_system_service),
) -> Response:
    if getattr(request.app.state, "model_ready", False):
        report = system_service.get_health()
        if report.status == "UP" and report.model_loaded:
            return Response(status_code=status.HTTP_204_NO_CONTENT)
    return Response(status_code=status.HTTP_503_SERVICE_UNAVAILABLE)


@router.get(
    "/model",
    response_model=ModelInfoResponse,
)
@router.get(
    "/model-info",
    response_model=ModelInfoResponse,
)
def model_info(
    system_service: SystemService = Depends(get_system_service),
) -> ModelInfoResponse:
    """
    Returns metadata about the currently deployed model.
    """
    return system_service.get_model_info()
