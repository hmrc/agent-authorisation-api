/*
 * Copyright 2024 HM Revenue & Customs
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

import play.api.mvc.Results.*
import play.api.mvc.{AnyContentAsEmpty, Result}
import play.api.test.FakeRequest
import uk.gov.hmrc.agentauthorisation.models.{AgentNotSubscribed, NotAnAgent}
import uk.gov.hmrc.agentauthorisation.support.BaseISpec
import uk.gov.hmrc.auth.core.AuthConnector
import uk.gov.hmrc.http.{Authorization, HeaderCarrier}

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

class AuthActionsISpec extends BaseISpec {

  object TestController extends AuthActions {

    override def authConnector: AuthConnector = app.injector.instanceOf[AuthConnector]

    given HeaderCarrier = HeaderCarrier(authorization = Some(Authorization("Bearer XYZ")))
    given FakeRequest[AnyContentAsEmpty.type] =
      FakeRequest().withHeaders("Authorization" -> "Bearer XYZ")

    def withAuthorisedAsAgent[A]: Result =
      super.withAuthorisedAsAgent { arn =>
        Future.successful(Ok(arn.value))
      }.futureValue
  }
  import TestController.given
  "withAuthorisedAsAgent" should {

    "call body with arn and isAllowlisted flag when valid agent" in {
      givenAuthorisedFor(
        "{}",
        s"""{
           |"affinityGroup":"Agent",
           |"allEnrolments": [
           |  { "key":"HMRC-AS-AGENT", "identifiers": [
           |    { "key":"AgentReferenceNumber", "value": "fooArn" }
           |  ]}
           |]}""".stripMargin
      )
      val result = TestController.withAuthorisedAsAgent
      status(result) shouldBe 200
      bodyOf(result) shouldBe "fooArn"
    }

    "return 401 UNAUTHORISED when no Bearer Token supplied" in {
      givenUnauthorisedWith("MissingBearerToken")
      val result = TestController.withAuthorisedAsAgent
      status(result) shouldBe 401
    }

    "return 403 FORBIDDEN when having InsufficientEnrolments" in {
      givenUnauthorisedWith("InsufficientEnrolments")
      val result = TestController.withAuthorisedAsAgent
      status(result) shouldBe 403
      result shouldBe NotAnAgent.toResult
    }

    "return 403 Not An Agent when agent not enrolled for service" in {
      givenAuthorisedFor(
        "{}",
        s"""{
           |"affinityGroup":"Individual",
           |"allEnrolments": [
           |  { "key":"HMRC-MTD-IT", "identifiers": [
           |    { "key":"MTDITID", "value": "fooMtdItId" }
           |  ]}
           |]}""".stripMargin
      )
      val result = TestController.withAuthorisedAsAgent
      result shouldBe NotAnAgent.toResult
    }

    "return 403 Agent Not Subscribed when expected agent's identifier missing" in {
      givenAuthorisedFor(
        "{}",
        s"""{
           |"affinityGroup":"Agent",
           |"allEnrolments": [
           |  { "key":"IR-SA", "identifiers": [
           |    { "key":"BAR", "value": "fooArn" }
           |  ]}
           |]}""".stripMargin
      )
      val result = TestController.withAuthorisedAsAgent
      result shouldBe AgentNotSubscribed.toResult
    }
  }
}
