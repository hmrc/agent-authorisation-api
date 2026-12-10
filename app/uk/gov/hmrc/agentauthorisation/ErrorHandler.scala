/*
 * Copyright 2023 HM Revenue & Customs
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package uk.gov.hmrc.agentauthorisation

import play.api.http.HeaderNames.ACCEPT
import play.api.http.Status._
import play.api.mvc._
import play.api.{Configuration, Logger}
import uk.gov.hmrc.agentauthorisation.binders.ErrorConstants
import uk.gov.hmrc.agentauthorisation.models.{
  ArnInvalidFormat,
  ApiVersion,
  ClientIdInvalidFormat,
  InvalidPayload,
  InvitationIdInvalidFormat,
  StandardBadRequest,
  StandardInternalServerError,
  StandardNotFound,
  StandardUnauthorised,
  UnsupportedService
}
import uk.gov.hmrc.play.audit.http.connector.AuditConnector
import uk.gov.hmrc.play.bootstrap.backend.http.JsonErrorHandler
import uk.gov.hmrc.play.bootstrap.config.HttpAuditEvent

import javax.inject.{Inject, Singleton}
import scala.concurrent.{ExecutionContext, Future}

@Singleton
class ErrorHandler @Inject() (auditConnector: AuditConnector, httpAuditEvent: HttpAuditEvent)(using
  ec: ExecutionContext,
  configuration: Configuration
) extends JsonErrorHandler(auditConnector, httpAuditEvent, configuration) {

  private val v3Enabled = configuration.getOptional[Boolean]("features.enable-v3").getOrElse(false)

  private def isMalformedV3Json(request: RequestHeader, message: String): Boolean =
    v3Enabled &&
      request.headers.get(ACCEPT).contains(ApiVersion.V3AcceptHeader) &&
      message.startsWith("Invalid Json")

  override def onClientError(request: RequestHeader, statusCode: Int, message: String): Future[Result] =
    super.onClientError(request, statusCode, message).map { auditedError =>
      Logger(getClass).warn(s"Client Side Error: $message from request: $request statusCode: $statusCode")
      statusCode match {
        case NOT_FOUND                                           =>
          StandardNotFound.toResult(using request)
        case BAD_REQUEST if message == ErrorConstants.ArnInvalid =>
          ArnInvalidFormat.toResult(using request)
        case BAD_REQUEST if message == ErrorConstants.ClientIdInvalid =>
          ClientIdInvalidFormat.toResult(using request)
        case BAD_REQUEST if message == ErrorConstants.InvitationIdInvalid =>
          InvitationIdInvalidFormat.toResult(using request)
        case BAD_REQUEST if message == ErrorConstants.ServiceUnsupported =>
          UnsupportedService.toResult(using request)
        case BAD_REQUEST if isMalformedV3Json(request, message) =>
          InvalidPayload.toResult(using request)
        case BAD_REQUEST  =>
          StandardBadRequest.toResult(using request)
        case UNAUTHORIZED =>
          StandardUnauthorised.toResult(using request)
        case _            =>
          auditedError
      }
    }

  private def piiSafeRequest(request: RequestHeader): String =
    s"method=${request.method} path=${request.path} reqId=${request.headers.get("X-Request-ID").getOrElse("-")}"

  override def onServerError(request: RequestHeader, exception: Throwable): Future[Result] =
    super
      .onServerError(request, exception)
      .map { _ =>
        Logger(getClass).warn(s"Server Side Error: $exception from request: ${piiSafeRequest(request)}")
        StandardInternalServerError.toResult(using request)
      }
}
