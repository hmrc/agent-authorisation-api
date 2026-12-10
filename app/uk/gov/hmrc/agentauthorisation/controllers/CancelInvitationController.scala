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

package uk.gov.hmrc.agentauthorisation.controllers

import play.api.Logger
import play.api.mvc._
import uk.gov.hmrc.agentauthorisation.actions.{ApiVersionAction, AuthorisedAgentAction, AuthorisedAgentRequest, VersionedAgentAction}
import uk.gov.hmrc.agentauthorisation.models._
import uk.gov.hmrc.agentauthorisation.services.CancelInvitationService
import uk.gov.hmrc.agentauthorisation.services.v3.CancelInvitationByIdV3Service
import uk.gov.hmrc.play.bootstrap.backend.controller.BackendController

import javax.inject.{Inject, Singleton}
import scala.concurrent.{ExecutionContext, Future}

@Singleton
class CancelInvitationController @Inject() (
  cancelInvitationService: CancelInvitationService,
  cancelInvitationByIdV3Service: CancelInvitationByIdV3Service,
  cc: ControllerComponents,
  apiVersionAction: ApiVersionAction,
  authorisedAgentAction: AuthorisedAgentAction,
  versionedAgentAction: VersionedAgentAction
)(using val ec: ExecutionContext)
    extends BackendController(cc) {

  def cancelInvitation(givenArn: Arn, invitationId: InvitationId): Action[AnyContent] =
    cc.actionBuilder.andThen(apiVersionAction).andThen(authorisedAgentAction(givenArn)).async { request =>
      cancelInvitationService
        .cancelInvitation(invitationId)(using request)
        .map {
          case Right(_) => NoContent
          case Left(errorResponse: ApiErrorResponse) =>
            errorResponse.toResult(using request)
        }
        .recoverWith { case e =>
          Logger(getClass).warn(s"Invitation Cancellation Failed: ${e.getMessage}")
          Future.failed(e)
        }
    }

  def cancelInvitationV3(givenArn: Arn, invitationId: InvitationId): Action[AnyContent] =
    versionedAgentAction.v3Only(givenArn): request =>
      handleV3Cancellation(invitationId, request)

  private def handleV3Cancellation(
    invitationId: InvitationId,
    request: AuthorisedAgentRequest[AnyContent]
  ): Future[Result] =
    cancelInvitationByIdV3Service.cancelInvitation(invitationId)(using request).map:
      case Right(())    => NoContent
      case Left(error) => error.toResult(using request)

}
