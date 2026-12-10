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

package uk.gov.hmrc.agentauthorisation.auth

import play.api.Logger
import play.api.mvc.{Request,RequestHeader, Result}
import uk.gov.hmrc.agentauthorisation.models._
import uk.gov.hmrc.agentauthorisation.models.Arn
import uk.gov.hmrc.auth.core.AuthProvider.GovernmentGateway
import uk.gov.hmrc.auth.core._
import uk.gov.hmrc.auth.core.retrieve.v2.Retrievals._
import uk.gov.hmrc.auth.core.retrieve.{Credentials, Retrieval, ~}
import uk.gov.hmrc.http.HeaderCarrier
import uk.gov.hmrc.play.http.HeaderCarrierConverter

import scala.concurrent.{ExecutionContext, Future}

trait AuthActions extends AuthorisedFunctions {

  // Keep this predicate limited to identity checks. Agent-access-control handlers collapse NO_RELATIONSHIP and
  // NO_ASSIGNMENT into InsufficientEnrolments, so those permission outcomes must be obtained from ACR instead.
  private val agentIdentityPredicate = AuthProviders(GovernmentGateway)
  private val affinityGroupAllEnrolls: Retrieval[Option[AffinityGroup] ~ Enrolments] = affinityGroup and allEnrolments
  private val agentDetails: Retrieval[Option[AffinityGroup] ~ Enrolments ~ Option[Credentials]] =
    affinityGroup and allEnrolments and credentials

  private def isAgent(group: AffinityGroup): Boolean =
    group.toString.contains("Agent")

  private def extractEnrolmentData(enrolls: Set[Enrolment], enrolKey: String, enrolId: String): Option[String] =
    enrolls
      .find(_.key == enrolKey)
      .flatMap(_.getIdentifier(enrolId))
      .map(_.value)

  private def enrolledAgentDetails(using
    hc: HeaderCarrier,
    ec: ExecutionContext
  ): Future[Either[ApiErrorResponse, (Arn, String)]] =
    authorised(agentIdentityPredicate)
      .retrieve(agentDetails) {
        case Some(affinity) ~ allEnrols ~ Some(credentials) =>
          (
            isAgent(affinity),
            extractEnrolmentData(allEnrols.enrolments, "HMRC-AS-AGENT", "AgentReferenceNumber")
          ) match {
            case (true, Some(arn)) => Future.successful(Right(Arn(arn) -> credentials.providerId))
            case (true, None) =>
              Logger(getClass).warn(
                s"Logged in user has Affinity Group: Agent but does not have Enrolment: HMRC-AS-AGENT"
              )
              Future.successful(Left(AgentNotSubscribed))
            case _ =>
              Logger(getClass).warn(s"Logged in user does not have Affinity Group: Agent. Discovered: $affinity")
              Future.successful(Left(NotAnAgent))
          }
        case _ =>
          Logger(getClass).warn(s"User Attempted to Login with Invalid Credentials")
          Future.successful(Left(NotAnAgent))
      }

  private def enrolledAgentArn(using hc: HeaderCarrier, ec: ExecutionContext): Future[Either[ApiErrorResponse, Arn]] =
    authorised(agentIdentityPredicate)
      .retrieve(affinityGroupAllEnrolls) {
        case Some(affinity) ~ allEnrols =>
          (
            isAgent(affinity),
            extractEnrolmentData(allEnrols.enrolments, "HMRC-AS-AGENT", "AgentReferenceNumber")
          ) match {
            case (true, Some(arn)) => Future.successful(Right(Arn(arn)))
            case (true, None) =>
              Logger(getClass).warn(
                s"Logged in user has Affinity Group: Agent but does not have Enrolment: HMRC-AS-AGENT"
              )
              Future.successful(Left(AgentNotSubscribed))
            case _ =>
              Logger(getClass).warn(s"Logged in user does not have Affinity Group: Agent. Discovered: $affinity")
              Future.successful(Left(NotAnAgent))
          }
        case _ =>
          Logger(getClass).warn(s"User Attempted to Login with Invalid Credentials")
          Future.successful(Left(NotAnAgent))
      }

  protected def authorisedAgentDetails[A](using
    ec: ExecutionContext,
    request: Request[A]
  ): Future[Either[ApiErrorResponse, (Arn, String)]] = {
    given HeaderCarrier = HeaderCarrierConverter.fromRequest(request)
    enrolledAgentDetails.recover {
      case _: InsufficientEnrolments =>
        Logger(getClass).warn(s"User has Insufficient Enrolments to Login")
        Left(NotAnAgent)
      case e: AuthorisationException =>
        Logger(getClass).warn(s"User has Missing Bearer Token in Header or: $e")
        Left(StandardUnauthorised)
    }
  }

  protected def authorisedAgentArn[A](using
    ec: ExecutionContext,
    request: Request[A]
  ): Future[Either[ApiErrorResponse, Arn]] = {
    given HeaderCarrier = HeaderCarrierConverter.fromRequest(request)
    enrolledAgentArn.recover {
      case _: InsufficientEnrolments =>
        Logger(getClass).warn(s"User has Insufficient Enrolments to Login")
        Left(NotAnAgent)
      case e: AuthorisationException =>
        Logger(getClass).warn(s"User has Missing Bearer Token in Header or: $e")
        Left(StandardUnauthorised)
    }
  }

  protected def withAuthorisedAsAgent[A](
    body: Arn => Future[Result]
  )(using ec: ExecutionContext, request: Request[A]): Future[Result] =
    authorisedAgentArn.flatMap {
      case Right(arn) => body(arn)
      case Left(error) => Future.successful(error.toResult(using request))
    }

  protected def validateArnInRequest(requestedArn: Arn)(block: => Future[Result])(using arn: Arn, request: RequestHeader): Future[Result] =
    if (requestedArn != arn) {
      Logger(getClass).warn(s"Requested Arn ${requestedArn.value} does not match to logged in Arn")
      Future successful NoPermissionOnAgency.toResult(using request)
    } else block
}
